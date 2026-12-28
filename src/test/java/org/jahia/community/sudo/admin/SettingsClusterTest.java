package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.audit.PostedEvents;
import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.community.sudo.cluster.FakeTopic;
import org.jahia.community.sudo.cluster.SudoCluster;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.ArgumentCaptor;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A processing node and a browsing node of a cluster whose configuration Cellar replicates: a
 * change of one file reaches the module of each node.
 */
public class SettingsClusterTest {

    private static final RuleForm ADMINS = new RuleForm("admins", List.of("alice"), List.of(), "root", List.of("password"));

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private FakeTopic topic;
    private AuditTrail audit;
    private Node processing;
    private Node browsing;
    private Map<String, String> properties;

    /** What runs later: the end of the wait of a change. The test decides when. */
    private static final class LaterScheduler implements MailScheduler {
        private final List<Runnable> tasks = new ArrayList<>();

        @Override
        public void schedule(Runnable task, long delayMillis) {
            tasks.add(task);
        }

        void runAll() {
            List<Runnable> due = new ArrayList<>(tasks);
            tasks.clear();
            due.forEach(Runnable::run);
        }
    }

    /** One node: the module, its mail and its scheduler. */
    private final class Node implements SettingsStore {
        private final SettingsAdminService service = new SettingsAdminService();
        private final MailGateway mail = mock(MailGateway.class);
        private final LaterScheduler later = new LaterScheduler();
        private final SudoCluster cluster;

        private Node(String nodeId, boolean isProcessing) throws IOException {
            this(nodeId, isProcessing, "jane");
        }

        private Node(String nodeId, boolean isProcessing, String userName) throws IOException {
            when(mail.isEnabled()).thenReturn(true);
            when(mail.send(any(), any(), anyString(), anyString())).thenReturn(true);
            AccessCheck access = mock(AccessCheck.class);
            when(access.isAllowed()).thenReturn(true);
            when(access.currentUserName()).thenReturn(userName);
            cluster = topic.node(nodeId, isProcessing);
            service.setCluster(cluster);
            service.setStore(this);
            service.setAccessCheck(access);
            service.setScheduler(later);
            service.setSnapshot(new SettingsSnapshot(folder.newFolder(nodeId).toPath().resolve("snapshot.properties")));
            service.setNotifier(new ChangeNotifier(mail, new ServerIdentity("host-" + nodeId, nodeId),
                    (task, delayMillis) -> task.run()));
            service.activate(new HashMap<>(properties));
        }

        @Override
        public StoredConfiguration read() {
            return new StoredConfiguration(properties, true, java.util.Set.of());
        }

        /** The ConfigurationAdmin of this node writes the file; Cellar then brings it to the other node. */
        @Override
        public void write(Map<String, String> newProperties) {
            properties = new TreeMap<>(newProperties);
            service.modified(new HashMap<>(newProperties));
            other(this).service.modified(new HashMap<>(newProperties));
        }

        SaveOutcome save(int durationSeconds) throws IOException {
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRemoteAddr()).thenReturn("192.0.2.10");
            String revision = service.read(request).getRevision();
            SettingsForm form = SettingsForm.builder().rules(List.of(ADMINS)).durationSeconds(durationSeconds).build();
            return service.save(request, new SaveRequest(form, revision, EnumSet.noneOf(Confirmation.class)));
        }

        String mailBody() {
            ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
            verify(mail).send(any(), any(), eq(ChangeMail.SUBJECT), body.capture());
            return body.getValue();
        }

        void sendsNoMail() {
            verify(mail, never()).send(any(), any(), anyString(), anyString());
        }
    }

    private Node other(Node node) {
        return node == processing ? browsing : processing;
    }

    @Before
    public void setUp() throws IOException {
        topic = new FakeTopic();
        properties = new TreeMap<>(Map.of("enabled", "true", "rule.admins.users", "alice"));
        processing = new Node("node-p", true);
        browsing = new Node("node-b", false);
        audit = AuditTrail.open();
    }

    @After
    public void tearDown() {
        audit.close();
        processing.service.deactivate();
        browsing.service.deactivate();
    }

    /** An edit of the file of one node, which Cellar brings to the other node. */
    private void editFile(String key, String value) {
        properties = new TreeMap<>(properties);
        properties.put(key, value);
        processing.service.modified(new HashMap<>(properties));
        browsing.service.modified(new HashMap<>(properties));
    }

    @Test
    public void aSavePostsOneEventInTheClusterAndAnEditOfTheFilePostsNone() throws IOException {
        PostedEvents posted = new PostedEvents();
        browsing.service.setSecurityEvents(posted.on(System::currentTimeMillis));
        processing.service.setSecurityEvents(posted.on(System::currentTimeMillis));

        browsing.save(60);
        editFile("elevation.maxAttempts", "7");

        assertEquals(java.util.List.of("SUDO_SETTINGS_CHANGED"), posted.types());
        assertEquals("jane", posted.last().get("actor"));
        assertEquals("192.0.2.10", posted.last().get("sourceIp"));
        assertEquals("elevation.durationSeconds", posted.last().get("changedSettings"));
    }

    @Test
    public void aSaveOnTheBrowsingNodeSendsOneMailThatNamesItsAuthorFromTheProcessingNode() throws IOException {
        assertEquals(SaveOutcome.Status.SAVED, browsing.save(60).getStatus());

        assertTrue(audit.lines().toString(), audit.lines().contains(
                "INFO sudo: SETTINGS_CHANGED via=page user=jane keys=[elevation.durationSeconds]"));
        assertTrue(audit.lines().toString(), audit.lines().contains(
                "INFO sudo: SETTINGS_CHANGED via=cluster user=jane node=node-b keys=[elevation.durationSeconds]"));
        browsing.sendsNoMail();
        String body = processing.mailBody();
        assertTrue(body, body.contains("Origin: page of the administration on the cluster node node-b, saved by jane"
                + " (as that node announced)\n"));
    }

    @Test
    public void aSaveWhoseAnnouncementWouldPassTheLimitOfAMessageIsSavedAndNotAnnouncedCut() throws IOException {
        browsing.service.deactivate();
        browsing = new Node("@:".repeat(50), false, "\u4E2D".repeat(250));

        assertEquals(SaveOutcome.Status.SAVED, browsing.save(60).getStatus());

        assertTrue(topic.sent().toString(), topic.sent().stream().noneMatch(sent -> sent.toString().contains("kind=saved")));
        assertEquals("60", properties.get("elevation.durationSeconds"));
    }

    @Test
    public void aSaveOnTheProcessingNodeIsMailedThereOnce() throws IOException {
        processing.save(60);

        assertTrue(processing.mailBody().contains("Origin: page of the administration, saved by jane\n"));
        browsing.sendsNoMail();
        assertTrue(audit.lines().toString(), audit.lines().contains(
                "INFO sudo: SETTINGS_CHANGED via=cluster user=jane node=node-p keys=[elevation.durationSeconds]"));
    }

    @Test
    public void theAnnouncementCanArriveAfterTheChange() throws IOException {
        topic.hold();
        browsing.save(60);
        processing.sendsNoMail();

        topic.deliverHeld();
        processing.later.runAll();

        String body = processing.mailBody();
        assertTrue(body, body.contains("on the cluster node node-b, saved by jane"));
        assertTrue(audit.lines().toString(), audit.lines().contains(
                "INFO sudo: SETTINGS_CHANGED via=cluster user=jane node=node-b keys=[elevation.durationSeconds]"));
    }

    @Test
    public void aChangeOfTheFileIsMailedOnceAfterItsWaitWithNoAuthor() {
        editFile("enabled", "false");
        processing.sendsNoMail();

        processing.later.runAll();
        browsing.later.runAll();

        String body = processing.mailBody();
        assertTrue(body, body.contains("Origin: file of this node or of another node of the cluster, author unknown\n"));
        browsing.sendsNoMail();
        String line = "INFO sudo: SETTINGS_CHANGED via=file user=- keys=[enabled]"
                + " file=\"this node or another node of the cluster\"";
        assertEquals(2, audit.lines().stream().filter(line::equals).count());
    }

    @Test
    public void aChangeThatWaitsIsReportedWhenTheModuleStops() {
        editFile("enabled", "false");

        processing.service.deactivate();

        verify(processing.mail, times(1)).send(any(), any(), anyString(), anyString());
        processing.later.runAll();
        verify(processing.mail, times(1)).send(any(), any(), anyString(), anyString());
    }

    @Test
    public void twoChangesOfTheFileAreEachMailed() {
        editFile("enabled", "false");
        editFile("enabled", "true");

        processing.later.runAll();

        ArgumentCaptor<String> bodies = ArgumentCaptor.forClass(String.class);
        verify(processing.mail, times(2)).send(any(), any(), eq(ChangeMail.SUBJECT), bodies.capture());
        assertTrue(bodies.getAllValues().get(0).contains("- enabled: true -> false\n"));
        assertTrue(bodies.getAllValues().get(1).contains("- enabled: false -> true\n"));
    }

    @Test
    public void aBrowsingNodeThatStartsWithADifferenceAuditsItAndSendsNoMail() {
        browsing.service.deactivate();
        properties = new TreeMap<>(properties);
        properties.put("enabled", "false");
        MailGateway mail = mock(MailGateway.class);
        SettingsAdminService restarted = new SettingsAdminService();
        restarted.setCluster(topic.node("node-b", false));
        restarted.setSnapshot(new SettingsSnapshot(folder.getRoot().toPath().resolve("node-b/snapshot.properties")));
        restarted.setNotifier(new ChangeNotifier(mail, new ServerIdentity("host", "node-b"), (task, d) -> task.run()));

        restarted.activate(new HashMap<>(properties));

        verify(mail, never()).send(any(), any(), anyString(), anyString());
        assertEquals(List.of("INFO sudo: SETTINGS_CHANGED via=offline user=- keys=[enabled]"
                + " file=\"this node or another node of the cluster\""), audit.lines());
        restarted.deactivate();
    }

    @Test
    public void theProcessingNodeReportsAtItsStartAChangeMadeWhileItWasStopped() {
        processing.service.deactivate();
        properties = new TreeMap<>(properties);
        properties.put("enabled", "false");
        MailGateway mail = mock(MailGateway.class);
        when(mail.isEnabled()).thenReturn(true);
        when(mail.send(any(), any(), anyString(), anyString())).thenReturn(true);
        SettingsAdminService restarted = new SettingsAdminService();
        restarted.setCluster(topic.node("node-p", true));
        restarted.setSnapshot(new SettingsSnapshot(folder.getRoot().toPath().resolve("node-p/snapshot.properties")));
        restarted.setNotifier(new ChangeNotifier(mail, new ServerIdentity("host", "node-p"), (task, d) -> task.run()));

        restarted.activate(new HashMap<>(properties));

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mail, times(1)).send(any(), any(), eq(ChangeMail.SUBJECT), body.capture());
        assertTrue(body.getValue(), body.getValue().contains("changed while the module was not running on this node"));
        restarted.deactivate();
    }

    @Test
    public void aMessageThatAnnouncesASaveChangesNoSetting() {
        topic.deliver("sudo1;kind=saved;node=node-x;user=mallory;revision="
                + ConfigProperties.revision(Map.of("enabled", "false")));

        processing.later.runAll();

        processing.sendsNoMail();
        assertEquals(List.of(), audit.lines());
        assertEquals("true", properties.get("enabled"));
    }
}
