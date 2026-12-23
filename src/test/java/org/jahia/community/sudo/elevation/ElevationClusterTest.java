package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.community.sudo.cluster.ClusterMessage;
import org.jahia.community.sudo.cluster.ClusterState;
import org.jahia.community.sudo.cluster.EndedElevation;
import org.jahia.community.sudo.cluster.EpochReason;
import org.jahia.community.sudo.cluster.FakeTopic;
import org.jahia.community.sudo.cluster.MessageKind;
import org.jahia.community.sudo.cluster.SudoCluster;
import org.jahia.community.sudo.config.KarafDataFile;
import org.jahia.community.sudo.proof.ProofVerifier;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.usermanager.JahiaGroupManagerService;
import org.jahia.services.usermanager.JahiaUser;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Two nodes of a cluster that share the HTTP session of alice, a user who is neither root nor a
 * member of the group administrators, as distributed-sessions shares it.
 */
public class ElevationClusterTest {

    private static final String ALICE_PATH = "/users/ab/alice";
    private static final String ROOT_PATH = "/users/root";
    private static final String ATTR = SudoConstants.SESSION_ATTR_ELEVATION;
    /** The tests do not wait for the acknowledgement of a node that cannot answer. */
    private static final long ACK_WAIT_MILLIS = 20L;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private long now;
    private FakeTopic topic;
    private AuditTrail audit;
    private JahiaUserManagerService userManager;
    private ProofVerifier passwordVerifier;
    private HttpServletRequest request;
    private Map<String, Object> sessionAttributes;
    private JahiaUser alice;
    private JCRUserNode aliceNode;
    private Path storeOfA;
    private ElevationService nodeA;
    private ElevationService nodeB;
    private final Map<String, SudoCluster> clusters = new HashMap<>();

    @Before
    public void setUp() throws IOException {
        now = 1_000_000L;
        topic = new FakeTopic();
        userManager = mock(JahiaUserManagerService.class);
        passwordVerifier = mock(ProofVerifier.class);
        when(passwordVerifier.getType()).thenReturn("password");
        alice = user("alice", ALICE_PATH, false);
        aliceNode = mock(JCRUserNode.class);
        when(aliceNode.getPath()).thenReturn(ALICE_PATH);
        when(userManager.lookupUserByPath(ALICE_PATH)).thenReturn(aliceNode);
        JahiaUser root = user("root", ROOT_PATH, true);
        JCRUserNode rootNode = mock(JCRUserNode.class);
        when(rootNode.getPath()).thenReturn(ROOT_PATH);
        when(rootNode.getJahiaUser()).thenReturn(root);
        when(userManager.getRootUserName()).thenReturn("root");
        when(userManager.lookupRootUser()).thenReturn(rootNode);
        when(userManager.lookupUserByPath(ROOT_PATH)).thenReturn(rootNode);
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong())).thenReturn(true);

        sessionAttributes = new HashMap<>();
        HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(anyString())).thenAnswer(i -> sessionAttributes.get(i.<String>getArgument(0)));
        doAnswer(i -> sessionAttributes.put(i.getArgument(0), i.getArgument(1)))
                .when(session).setAttribute(anyString(), any());
        doAnswer(i -> sessionAttributes.remove(i.<String>getArgument(0))).when(session).removeAttribute(anyString());
        when(session.getCreationTime()).thenReturn(400_000L);
        request = mock(HttpServletRequest.class);
        when(request.getSession(false)).thenReturn(session);
        when(request.getRemoteAddr()).thenReturn("192.0.2.10");
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(alice);

        storeOfA = folder.newFolder("node-a").toPath().resolve(RevocationStore.FILE_NAME);
        nodeA = start("node-a", true, storeOfA, settings());
        nodeB = start("node-b", false, folder.newFolder("node-b").toPath().resolve(RevocationStore.FILE_NAME),
                settings());
        audit = AuditTrail.open();
    }

    @After
    public void tearDown() {
        audit.close();
    }

    private static JahiaUser user(String name, String path, boolean root) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn(name);
        when(user.getName()).thenReturn(name);
        when(user.getLocalPath()).thenReturn(path);
        when(user.isRoot()).thenReturn(root);
        return user;
    }

    private static Map<String, Object> settings(String... extra) {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.admins.users", "alice");
        properties.put("elevation.maxAttempts", "3");
        for (int i = 0; i < extra.length; i += 2) {
            properties.put(extra[i], extra[i + 1]);
        }
        return properties;
    }

    /** Starts the module on a node, as OSGi does, with its file of the revocation state. */
    private ElevationService start(String nodeId, boolean processing, Path store, Map<String, Object> properties) {
        ElevationService service = new ElevationService();
        service.setClock(() -> now);
        service.setUserManager(userManager);
        service.setGroupManager(mock(JahiaGroupManagerService.class));
        service.addVerifier(passwordVerifier);
        SudoCluster cluster = topic.node(nodeId, processing, () -> now);
        clusters.put(nodeId, cluster);
        service.setCluster(cluster);
        service.setAckWaitMillis(ACK_WAIT_MILLIS);
        service.setRevocationStore(new RevocationStore(new KarafDataFile(store)));
        // The tests read the file at once: the state is written in the thread that changes it.
        service.setWriteScheduler(Revocation.WriteScheduler.INLINE);
        service.activate(properties);
        return service;
    }

    private boolean isElevatedOn(ElevationService node) {
        return node.resolve(request, alice).isPresent();
    }

    // ---------------------------------------------------------------- the elevation follows the session

    @Test
    public void anElevationGrantedOnOneNodeIsHonouredOnTheOther() {
        assertTrue(nodeA.elevate(request, "password", "s3cret", null).isSuccess());

        assertTrue(isElevatedOn(nodeB));
        assertEquals(ROOT_PATH, nodeB.resolve(request, alice).orElseThrow().getElevation().getTargetUserPath());
        assertTrue("and still on the node that granted it", isElevatedOn(nodeA));
    }

    @Test
    public void theElevationExpiresOnEveryNode() {
        nodeA.elevate(request, "password", "s3cret", null);

        now += 900_000L;

        assertFalse(isElevatedOn(nodeB));
        assertFalse(isElevatedOn(nodeA));
    }

    @Test
    public void aDropOnOneNodeEndsTheElevationOnTheOther() {
        nodeA.elevate(request, "password", "s3cret", null);

        nodeB.drop(request);

        assertFalse(isElevatedOn(nodeA));
    }

    // ---------------------------------------------------------------- an elevation ended on one node stays ended

    private static final String BROUGHT_BACK = "INFO sudo: ENDED_ELEVATION_REFUSED user=alice target=" + ROOT_PATH
            + " the elevation was ended before; a request carried a copy of the session from before the end";

    private String storedRecord() {
        return (String) sessionAttributes.get(ATTR);
    }

    private static String idOf(String stored) {
        return Elevation.decode(stored).orElseThrow().getId();
    }

    private long countOf(String line) {
        return audit.lines().stream().filter(line::equals).count();
    }

    private List<String> sentOfKind(String kind) {
        List<String> found = new ArrayList<>();
        topic.sent().forEach(message -> {
            if (String.valueOf(message).startsWith("sudo1;kind=" + kind + ";")) {
                found.add(String.valueOf(message));
            }
        });
        return found;
    }

    @Test
    public void aDropOnOneNodeStaysADropOnTheOtherWhenALaterWriteOfTheSessionBringsItBack() {
        nodeA.elevate(request, "password", "s3cret", null);
        String granted = storedRecord();

        nodeB.drop(request);
        // A request of the same session on node A read the session before the drop, and writes it back after it.
        sessionAttributes.put(ATTR, granted);

        assertFalse(isElevatedOn(nodeA));
        assertFalse("the record is removed again", sessionAttributes.containsKey(ATTR));
        sessionAttributes.put(ATTR, granted);
        assertFalse(isElevatedOn(nodeB));
        assertFalse(sessionAttributes.containsKey(ATTR));
        assertEquals("one line on each node", 2, countOf(BROUGHT_BACK));
    }

    @Test
    public void anElevationThatComesBackAgainAndAgainIsAuditedOnceOnANode() {
        nodeA.elevate(request, "password", "s3cret", null);
        String granted = storedRecord();
        nodeA.drop(request);

        for (int i = 0; i < 5; i++) {
            sessionAttributes.put(ATTR, granted);
            assertFalse(isElevatedOn(nodeA));
        }

        assertEquals(1, countOf(BROUGHT_BACK));
    }

    @Test
    public void aDropTellsTheOtherNodesTheIdentifierOfTheElevationWithItsExpiryAndEpoch() throws Exception {
        nodeA.elevate(request, "password", "s3cret", null);
        Elevation granted = Elevation.decode(storedRecord()).orElseThrow();

        nodeB.drop(request);

        List<String> ended = sentOfKind("ended");
        assertEquals(1, ended.size());
        ClusterMessage message = ClusterMessage.decode(ended.get(0));
        assertEquals("node-b", message.getNode());
        assertEquals(List.of(new EndedElevation(granted.getId(), granted.getExpiresAt(), granted.getEpoch())),
                message.getEnded());
    }

    @Test
    public void aDropWithoutAnElevationTellsNothing() {
        nodeA.drop(request);

        assertTrue(sentOfKind("ended").isEmpty());
    }

    @Test
    public void aNewElevationAfterADropIsHonouredOnEveryNode() {
        nodeA.elevate(request, "password", "s3cret", null);
        nodeA.drop(request);

        assertTrue(nodeB.elevate(request, "password", "s3cret", null).isSuccess());

        assertTrue(isElevatedOn(nodeA));
        assertTrue(isElevatedOn(nodeB));
    }

    @Test
    public void aNodeThatMissedTheEndLearnsItWhenItStartsBeforeItHonoursAnyElevation() {
        nodeA.elevate(request, "password", "s3cret", null);
        String granted = storedRecord();
        nodeB.deactivate();
        nodeA.drop(request);
        // Node A answers the question of a node at most once in this interval.
        now += Revocation.SYNC_REPLY_INTERVAL_MILLIS;
        int before = topic.sent().size();

        ElevationService restarted = start("node-b", false, folder.getRoot().toPath().resolve("node-b")
                .resolve(RevocationStore.FILE_NAME), settings());
        sessionAttributes.put(ATTR, granted);

        assertEquals(ClusterState.READY, restarted.getClusterState());
        assertFalse(isElevatedOn(restarted));
        assertFalse("refused, not only suspended", sessionAttributes.containsKey(ATTR));
        List<String> answer = new ArrayList<>();
        topic.sent().subList(before, topic.sent().size()).forEach(message -> {
            if (String.valueOf(message).contains(";node=node-a;")) {
                answer.add(String.valueOf(message));
            }
        });
        assertEquals(answer.toString(), 2, answer.size());
        assertTrue("the end comes before the epoch, which lets the node start: " + answer,
                answer.get(0).startsWith("sudo1;kind=ended;") && answer.get(1).startsWith("sudo1;kind=epoch;"));
    }

    @Test
    public void anEndThatANodeMissedReachesItWithTheTimerOfTheOtherNode() {
        nodeA.elevate(request, "password", "s3cret", null);
        String granted = storedRecord();
        topic.hold();
        nodeB.drop(request);
        topic.dropHeld();
        sessionAttributes.put(ATTR, granted);
        assertTrue("node A did not hear of the end", isElevatedOn(nodeA));

        now += SudoCluster.HEARTBEAT_MILLIS;
        clusters.get("node-b").tick();

        assertFalse(isElevatedOn(nodeA));
    }

    @Test
    public void aNodeKeepsTheElevationsThatItEndedAcrossARestartWhenNoOtherNodeTellsIt() {
        nodeA.elevate(request, "password", "s3cret", null);
        String granted = storedRecord();
        nodeA.drop(request);
        nodeA.deactivate();

        ElevationService alone = new ElevationService();
        alone.setClock(() -> now);
        alone.setUserManager(userManager);
        alone.setGroupManager(mock(JahiaGroupManagerService.class));
        alone.addVerifier(passwordVerifier);
        alone.setRevocationStore(new RevocationStore(new KarafDataFile(storeOfA)));
        alone.activate(settings());
        sessionAttributes.put(ATTR, granted);

        assertFalse("no other node tells it, its own file does", isElevatedOn(alone));
    }

    @Test
    public void anEndOfAnotherNodeEndsOnlyTheElevationThatItNames() {
        nodeA.elevate(request, "password", "s3cret", null);
        Elevation granted = nodeA.resolve(request, alice).orElseThrow().getElevation();

        topic.deliver(ClusterMessage.ended("node-x", List.of(new EndedElevation("f".repeat(32),
                granted.getExpiresAt(), granted.getEpoch()))).encode());

        assertTrue(isElevatedOn(nodeA));
        assertTrue(isElevatedOn(nodeB));
        assertTrue(audit.lines().contains("INFO sudo: ELEVATION_ENDED via=cluster node=node-x count=1"));
    }

    @Test
    public void noEndCanStartOrExtendAnElevation() {
        nodeA.elevate(request, "password", "s3cret", null);
        Elevation granted = Elevation.decode(storedRecord()).orElseThrow();
        sessionAttributes.clear();

        topic.deliver(ClusterMessage.ended("node-x", List.of(new EndedElevation(granted.getId(),
                granted.getExpiresAt() + 3_600_000L, granted.getEpoch()))).encode());
        assertFalse(isElevatedOn(nodeA));
        sessionAttributes.put(ATTR, granted.encode());

        assertFalse("an end names an elevation to refuse, never one to honour", isElevatedOn(nodeA));
        assertFalse(isElevatedOn(nodeB));
    }

    @Test
    public void anEndThatIsNotValidIsIgnoredWithAWarningAtMostOnceAMinute() {
        nodeA.elevate(request, "password", "s3cret", null);

        topic.deliver("sudo1;kind=ended;node=node-x;elevations=" + idOf(storedRecord()));
        topic.deliver("sudo1;kind=ended;node=node-x;elevations=" + idOf(storedRecord()) + "%3A1");

        assertTrue(isElevatedOn(nodeA));
        assertTrue(audit.lines().toString(),
                audit.lines().contains("WARN sudo: CLUSTER_MESSAGE_IGNORED reason=BAD_FIELD count=1"));
        assertEquals(2, audit.lines().stream().filter(line -> line.contains("CLUSTER_MESSAGE_IGNORED")).count());
    }

    @Test
    public void anEndWithAnEpochFarInTheFutureIsRefused() {
        nodeA.elevate(request, "password", "s3cret", null);
        Elevation granted = Elevation.decode(storedRecord()).orElseThrow();

        topic.deliver(ClusterMessage.ended("node-x", List.of(new EndedElevation(granted.getId(),
                granted.getExpiresAt(), now + Revocation.MAX_FUTURE_MILLIS + 1L))).encode());

        assertTrue(audit.lines().contains("WARN sudo: CLUSTER_MESSAGE_IGNORED reason=EPOCH_IN_THE_FUTURE count=1"));
    }

    @Test
    public void manyEndsOfAnotherNodeWriteABoundedNumberOfAuditLines() {
        for (int i = 0; i < 100; i++) {
            topic.deliver(ClusterMessage.ended("node-x", List.of(new EndedElevation(String.format("%032x", i),
                    now + 900_000L, now))).encode());
        }

        long lines = audit.lines().stream().filter(line -> line.contains("ELEVATION_ENDED via=cluster")).count();
        assertTrue("lines: " + lines, lines <= 2 * 10);
    }

    @Test
    public void aFullListOnANodeEndsEveryElevationOnEveryNodeInsteadOfForgettingAnEnd() {
        nodeA.elevate(request, "password", "s3cret", null);
        List<EndedElevation> batch = new ArrayList<>();
        for (int i = 0; i <= Revocation.MAX_ENDED; i++) {
            batch.add(new EndedElevation(String.format("%032x", i), now + 900_000L, now));
            if (batch.size() == ClusterMessage.MAX_ENDED) {
                topic.deliver(ClusterMessage.ended("node-x", batch).encode());
                batch.clear();
            }
        }
        topic.deliver(ClusterMessage.ended("node-x", batch).encode());

        assertFalse(isElevatedOn(nodeA));
        assertFalse(isElevatedOn(nodeB));
        // The line names the users with the most grants: alice elevated once, and both nodes heard of it.
        assertTrue(audit.lines().toString(), audit.lines().contains("WARN sudo: ENDED_LIST_FULL size="
                + Revocation.MAX_ENDED + " every elevation is ended instead of forgetting an ended one"
                + " largest-grants=[" + ALICE_PATH + ":1]"));
        assertTrue(audit.lines().toString(), audit.lines().stream().anyMatch(line ->
                line.startsWith("INFO sudo: ELEVATIONS_ENDED via=cluster node=node-") && line.contains("reason=list_full")));
        assertTrue("a new elevation works", nodeA.elevate(request, "password", "s3cret", null).isSuccess());
        assertTrue(isElevatedOn(nodeB));
    }

    @Test
    public void theTimerTellsTheEndsThatStillMatterInOneSmallMessage() {
        nodeA.elevate(request, "password", "s3cret", null);
        nodeA.drop(request);
        int before = topic.sent().size();

        now += SudoCluster.HEARTBEAT_MILLIS;
        clusters.get("node-a").tick();

        assertEquals("one end and one epoch", before + 2, topic.sent().size());
        now += 900_000L + Revocation.ENDED_MARGIN_MILLIS;
        before = topic.sent().size();
        clusters.get("node-a").tick();
        assertEquals("an end that expired is not told again", before + 1, topic.sent().size());
    }

    @Test
    public void theTimerTellsEveryEndThatStillMattersInTurnNotOnlyTheNewest() throws Exception {
        nodeB.elevate(request, "password", "s3cret", null);
        long epoch = Elevation.decode(storedRecord()).orElseThrow().getEpoch();
        List<EndedElevation> ends = new ArrayList<>();
        for (int i = 0; i < 3 * ClusterMessage.MAX_ENDED / 2; i++) {
            ends.add(new EndedElevation(String.format("%032x", i), now + 900_000L, epoch));
        }
        topic.deliver(ClusterMessage.ended("node-x", ends.subList(0, ClusterMessage.MAX_ENDED)).encode());
        topic.deliver(ClusterMessage.ended("node-x", ends.subList(ClusterMessage.MAX_ENDED, ends.size())).encode());
        int before = topic.sent().size();

        now += SudoCluster.HEARTBEAT_MILLIS;
        clusters.get("node-b").tick();

        List<EndedElevation> told = new ArrayList<>();
        for (Object message : topic.sent().subList(before, topic.sent().size())) {
            ClusterMessage decoded = ClusterMessage.decode(message);
            if (decoded.getKind() == MessageKind.ENDED && "node-b".equals(decoded.getNode())) {
                told.addAll(decoded.getEnded());
            }
        }
        assertEquals("every end, in two messages", ends, told);
    }

    // ---------------------------------------------------------------- a write that brings back an older record

    @Test
    public void aRecordWrittenBackAfterARevocationIsRefusedOnEveryNode() {
        nodeA.elevate(request, "password", "s3cret", null);
        String granted = storedRecord();

        nodeB.revokeAll();
        sessionAttributes.put(ATTR, granted);

        assertFalse(isElevatedOn(nodeA));
        sessionAttributes.put(ATTR, granted);
        assertFalse(isElevatedOn(nodeB));
    }

    @Test
    public void aRecordWrittenBackAfterAChangeOfTheSettingsIsRefusedOnEveryNode() {
        nodeA.elevate(request, "password", "s3cret", null);
        String granted = storedRecord();

        nodeA.configure(settings("elevation.durationSeconds", "600"));
        nodeB.configure(settings("elevation.durationSeconds", "600"));
        sessionAttributes.put(ATTR, granted);

        assertFalse(isElevatedOn(nodeB));
        sessionAttributes.put(ATTR, granted);
        assertFalse(isElevatedOn(nodeA));
    }

    // ---------------------------------------------------------------- revocation

    @Test
    public void aRevocationOnOneNodeEndsTheElevationsInUseOnTheOther() {
        nodeA.elevate(request, "password", "s3cret", null);

        nodeB.revokeAll();

        assertFalse(isElevatedOn(nodeA));
        assertTrue(audit.lines().toString(), audit.lines().contains("WARN sudo: REVOKED_ALL via=command node=node-b"
                + " every elevation is ended; the other nodes are told acknowledged=[node-a] silent=[]"));
        assertTrue(audit.lines().contains(
                "WARN sudo: REVOKED_ALL via=cluster node=node-b every elevation granted before is ended"));
    }

    @Test
    public void anElevationGrantedAfterARevocationIsHonouredOnEveryNode() {
        nodeB.revokeAll();
        now += 1L;

        nodeA.elevate(request, "password", "s3cret", null);

        assertTrue(isElevatedOn(nodeB));
    }

    @Test
    public void theRevocationWinsOverAGrantOfANodeThatHadNotHeardOfItYet() {
        topic.hold();
        nodeB.revokeAll();
        nodeA.elevate(request, "password", "s3cret", null);
        assertTrue("node A does not know the revocation yet", isElevatedOn(nodeA));

        topic.deliverHeld();

        assertFalse(isElevatedOn(nodeA));
    }

    @Test
    public void theEpochsOfTheNodesMeetWhateverTheirClocks() {
        // Node B revokes with a clock one minute ahead: the epoch is a number that every node takes, not a
        // time that each node compares with its own clock.
        long[] clockOfB = {now + 60_000L};
        nodeB.setClock(() -> clockOfB[0]);
        nodeB.revokeAll();

        nodeA.elevate(request, "password", "s3cret", null);

        assertTrue(isElevatedOn(nodeB));
        assertTrue(isElevatedOn(nodeA));
    }

    // ---------------------------------------------------------------- settings

    @Test
    public void aChangeOfTheSettingsEndsEveryElevationOnEveryNode() {
        nodeA.elevate(request, "password", "s3cret", null);

        nodeA.configure(settings("elevation.durationSeconds", "600"));
        nodeB.configure(settings("elevation.durationSeconds", "600"));

        assertFalse(isElevatedOn(nodeB));
        assertFalse(isElevatedOn(nodeA));
        assertTrue(nodeA.elevate(request, "password", "s3cret", null).isSuccess());
        assertTrue("an elevation under the new settings is honoured everywhere", isElevatedOn(nodeB));
    }

    @Test
    public void settingsThatComeBackDoNotBringBackAnElevationOfBefore() {
        nodeA.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);

        nodeA.configure(settings("elevation.durationSeconds", "600"));
        nodeB.configure(settings("elevation.durationSeconds", "600"));
        nodeA.configure(settings());
        nodeB.configure(settings());
        sessionAttributes.put(ATTR, granted);

        assertFalse(isElevatedOn(nodeB));
        assertFalse(isElevatedOn(nodeA));
    }

    @Test
    public void aNodeThatDidNotReadTheNewSettingsYetEndsAnElevationThatTheyGranted() {
        // Fail closed: node B cannot check an elevation under settings that it does not know.
        nodeA.configure(settings("elevation.durationSeconds", "600"));
        nodeA.elevate(request, "password", "s3cret", null);

        assertFalse(isElevatedOn(nodeB));
    }

    // ---------------------------------------------------------------- restarts

    @Test
    public void aRestartOfANodeKeepsTheElevationsOfTheSessions() {
        nodeA.elevate(request, "password", "s3cret", null);

        nodeA.deactivate();
        ElevationService restarted = start("node-a", true, storeOfA, settings());

        assertTrue(isElevatedOn(restarted));
        assertTrue(isElevatedOn(nodeB));
    }

    @Test
    public void aRestartAfterAChangeOfTheSettingsEndsEveryElevationOnEveryNode() {
        nodeA.elevate(request, "password", "s3cret", null);
        nodeA.deactivate();

        // The file of node A changed while the module was stopped there.
        ElevationService restarted = start("node-a", true, storeOfA, settings("elevation.durationSeconds", "600"));
        nodeB.configure(settings("elevation.durationSeconds", "600"));

        assertFalse(isElevatedOn(restarted));
        assertFalse(isElevatedOn(nodeB));
    }

    @Test
    public void aNodeThatWasStoppedDuringARevocationLearnsItWhenItStarts() {
        nodeA.elevate(request, "password", "s3cret", null);
        nodeA.deactivate();

        nodeB.revokeAll();
        ElevationService restarted = start("node-a", true, storeOfA, settings());

        assertFalse(isElevatedOn(restarted));
    }

    @Test
    public void aNodeKeepsTheRevocationsThatItKnewAcrossARestart() {
        nodeA.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);
        nodeA.revokeAll();
        nodeA.deactivate();

        ElevationService alone = new ElevationService();
        alone.setClock(() -> now);
        alone.setUserManager(userManager);
        alone.setGroupManager(mock(JahiaGroupManagerService.class));
        alone.addVerifier(passwordVerifier);
        alone.setRevocationStore(new RevocationStore(new KarafDataFile(storeOfA)));
        alone.activate(settings());
        sessionAttributes.put(ATTR, granted);

        assertFalse("no other node tells it, its own file does", isElevatedOn(alone));
    }

    @Test
    public void aStateThatCannotBeReadEndsEveryElevationAtTheStart() throws IOException {
        nodeA.elevate(request, "password", "s3cret", null);
        nodeA.deactivate();
        Files.write(storeOfA, "epoch=not-a-number\n".getBytes(StandardCharsets.UTF_8));
        now += 1L;

        ElevationService restarted = start("node-a", true, storeOfA, settings());

        assertFalse(isElevatedOn(restarted));
        assertTrue(audit.lines().contains("WARN sudo: REVOCATION_STATE_FAILED operation=read reason=IOException"));
    }

    @Test
    public void withoutADataFolderARestartEndsEveryElevation() {
        nodeA.elevate(request, "password", "s3cret", null);
        nodeA.deactivate();
        now += 1L;

        ElevationService restarted = start("node-a", true, null, settings());

        assertFalse(isElevatedOn(restarted));
    }

    // ---------------------------------------------------------------- failed proofs

    @Test
    public void failedProofsSpreadOverTheNodesReachTheLimitOnce() {
        assertEquals(ElevationError.PROOF_FAILED, nodeA.elevate(request, "password", "wrong", null).getError());
        assertEquals(ElevationError.PROOF_FAILED, nodeB.elevate(request, "password", "wrong", null).getError());
        assertEquals(ElevationError.PROOF_FAILED, nodeA.elevate(request, "password", "wrong", null).getError());

        assertEquals(ElevationError.THROTTLED, nodeB.elevate(request, "password", "s3cret", null).getError());
        assertEquals(ElevationError.THROTTLED, nodeA.elevate(request, "password", "s3cret", null).getError());
        assertTrue(audit.lines().contains("INFO sudo: PROOF_FAILURE_COUNTED via=cluster node=node-a path=" + ALICE_PATH));
    }

    @Test
    public void aFailureOfAnotherNodeNeverTouchesTheAccount() throws Exception {
        for (int i = 0; i < 5; i++) {
            nodeA.elevate(request, "password", "wrong", null);
        }

        verify(aliceNode, never()).setProperty(anyString(), anyBoolean());
        verify(aliceNode, never()).setProperty(anyString(), anyString());
    }

    @Test
    public void eachFailedProofSendsOneSmallMessage() {
        int before = topic.sent().size();

        nodeA.elevate(request, "password", "wrong", null);

        assertEquals(before + 1, topic.sent().size());
        assertEquals("sudo1;kind=failure;node=node-a;user=%2Fusers%2Fab%2Falice",
                topic.sent().get(topic.sent().size() - 1));
    }

    // ---------------------------------------------------------------- the budget of grants of a user

    @Test
    public void aUserWhoGoesFromNodeToNodeMeetsOneBudget() {
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            ElevationService node = i % 2 == 0 ? nodeA : nodeB;
            assertTrue("grant " + i, node.elevate(request, "password", "s3cret", null).isSuccess());
            node.drop(request);
        }

        assertEquals(ElevationError.ELEVATION_LIMIT, nodeA.elevate(request, "password", "s3cret", null).getError());
        assertEquals(ElevationError.ELEVATION_LIMIT, nodeB.elevate(request, "password", "s3cret", null).getError());
    }

    @Test
    public void eachGrantSendsOneSmallMessageWithTheDigestOfThePathOfTheUser() {
        int before = topic.sent().size();

        nodeA.elevate(request, "password", "s3cret", null);

        assertEquals(before + 1, topic.sent().size());
        assertEquals("sudo1;kind=granted;node=node-a;user=" + GrantLedger.digest(ALICE_PATH),
                topic.sent().get(topic.sent().size() - 1));
    }

    @Test
    public void aUserWhosePathAMessageCannotCarryMeetsOneBudgetAndKeepsItAcrossARestart() {
        // An external user provider can give a path with a soft hyphen, which no message carries.
        String oddPath = "/users/ab/ops\u00ADadmin";
        when(alice.getLocalPath()).thenReturn(oddPath);
        when(userManager.lookupUserByPath(oddPath)).thenReturn(aliceNode);
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            ElevationService node = i % 2 == 0 ? nodeA : nodeB;
            assertTrue("grant " + i, node.elevate(request, "password", "s3cret", null).isSuccess());
            node.drop(request);
        }
        assertEquals(ElevationError.ELEVATION_LIMIT, nodeB.elevate(request, "password", "s3cret", null).getError());
        nodeA.deactivate();

        ElevationService restarted = start("node-a", true, storeOfA, settings());

        assertEquals(ElevationError.ELEVATION_LIMIT, restarted.elevate(request, "password", "s3cret", null).getError());
        assertTrue(audit.lines().toString(), audit.lines().stream().noneMatch(line -> line.contains("REVOCATION_STATE_FAILED")));
    }

    @Test
    public void theGrantsThatOtherNodesTellCostABoundedWorkInASecond() {
        for (int i = 0; i < 2 * ClusterElevations.GRANTS_PER_SECOND; i++) {
            topic.deliver(ClusterMessage.granted("node-x", GrantLedger.digest("/users/" + i)).encode());
        }
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            topic.deliver(ClusterMessage.granted("node-x", GrantLedger.digest(ALICE_PATH)).encode());
        }

        assertTrue("the grants beyond the budget of the second are not counted",
                nodeA.elevate(request, "password", "s3cret", null).isSuccess());
        assertTrue(audit.lines().toString(),
                audit.lines().contains("WARN sudo: CLUSTER_MESSAGE_IGNORED reason=GRANTED_OVER_BUDGET count=1"));
        now += 1_000L;
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            topic.deliver(ClusterMessage.granted("node-x", GrantLedger.digest(ALICE_PATH)).encode());
        }
        assertEquals("a second later they count again", ElevationError.ELEVATION_LIMIT,
                nodeA.elevate(request, "password", "s3cret", null).getError());
    }

    @Test
    public void aRevocationClearsTheBudgetsOnEveryNodeAndAChangeOfTheSettingsDoesNot() {
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            ElevationService node = i % 2 == 0 ? nodeA : nodeB;
            assertTrue("grant " + i, node.elevate(request, "password", "s3cret", null).isSuccess());
            node.drop(request);
        }
        nodeA.configure(settings("elevation.maxAttempts", "4"));
        nodeB.configure(settings("elevation.maxAttempts", "4"));
        assertEquals(ElevationError.ELEVATION_LIMIT, nodeA.elevate(request, "password", "s3cret", null).getError());
        assertEquals(ElevationError.ELEVATION_LIMIT, nodeB.elevate(request, "password", "s3cret", null).getError());

        nodeA.revokeAll();

        assertTrue(nodeB.elevate(request, "password", "s3cret", null).isSuccess());
        nodeB.drop(request);
        assertTrue(nodeA.elevate(request, "password", "s3cret", null).isSuccess());
    }

    @Test
    public void theBudgetOfAUserSurvivesARestartOfTheNode() {
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            nodeA.elevate(request, "password", "s3cret", null);
            nodeA.drop(request);
        }
        nodeA.deactivate();

        ElevationService restarted = start("node-a", true, storeOfA, settings());

        assertEquals(ElevationError.ELEVATION_LIMIT,
                restarted.elevate(request, "password", "s3cret", null).getError());
    }

    @Test
    public void aGrantOfAnotherNodeWithAPathThatIsNotValidIsIgnored() {
        topic.deliver("sudo1;kind=granted;node=node-x;user=alice");

        assertTrue(nodeA.elevate(request, "password", "s3cret", null).isSuccess());
        assertTrue(audit.lines().contains("WARN sudo: CLUSTER_MESSAGE_IGNORED reason=BAD_FIELD count=1"));
    }

    // ---------------------------------------------------------------- messages are input

    @Test
    public void noMessageCanStartAnElevation() {
        topic.deliver(ClusterMessage.epoch("node-x", now - 1L, EpochReason.SYNC).encode());
        topic.deliver(ClusterMessage.sync("node-x").encode());
        topic.deliver(ClusterMessage.failure("node-x", ALICE_PATH).encode());
        topic.deliver("sudo1;kind=grant;node=node-x;user=%2Fusers%2Fab%2Falice;target=root");

        assertTrue(sessionAttributes.isEmpty());
        assertFalse(isElevatedOn(nodeA));
    }

    @Test
    public void noMessageCanExtendAnElevation() {
        nodeA.elevate(request, "password", "s3cret", null);
        long expiresAt = nodeA.resolve(request, alice).orElseThrow().getElevation().getExpiresAt();

        topic.deliver(ClusterMessage.epoch("node-x", 1L, EpochReason.REVOKE).encode());
        now = expiresAt;

        assertFalse(isElevatedOn(nodeA));
    }

    @Test
    public void anEpochFarInTheFutureIsRefused() {
        nodeA.elevate(request, "password", "s3cret", null);

        topic.deliver(ClusterMessage.epoch("node-x", now + Revocation.MAX_FUTURE_MILLIS + 1L, EpochReason.REVOKE)
                .encode());

        assertTrue(isElevatedOn(nodeA));
        assertTrue(audit.lines().contains("WARN sudo: CLUSTER_MESSAGE_IGNORED reason=EPOCH_IN_THE_FUTURE count=1"));
    }

    @Test
    public void aNodeThatStartsGetsTheEpochOfTheOthersOnce() {
        nodeB.revokeAll();
        int before = topic.sent().size();

        topic.deliver(ClusterMessage.sync("node-c").encode());
        topic.deliver(ClusterMessage.sync("node-c").encode());

        assertEquals("each node answers at most once in ten seconds", before + 2, topic.sent().size());
        assertTrue(String.valueOf(topic.sent().get(before)).contains("reason=sync"));
    }

    @Test
    public void aSingleServerSendsNothing() {
        SudoCluster single = new SudoCluster();
        single.setRole(FakeTopic.role(null, true));
        ElevationService alone = new ElevationService();
        alone.setClock(() -> now);
        alone.setUserManager(userManager);
        alone.setGroupManager(mock(JahiaGroupManagerService.class));
        alone.addVerifier(passwordVerifier);
        alone.setCluster(single);
        alone.activate(settings());
        int before = topic.sent().size();

        alone.elevate(request, "password", "wrong", null);
        alone.revokeAll();

        assertEquals(before, topic.sent().size());
        assertTrue(audit.lines().contains("WARN sudo: REVOKED_ALL every elevation is ended"));
    }

    @Test
    public void aRevocationSaysThatItReachedEveryNode() {
        assertEquals(RevocationReach.EVERY_NODE, nodeA.revokeAll().getReach());
    }

    @Test
    public void aRevocationThatCannotBeToldSaysSoAndStillEndsTheElevationsOfItsNode() {
        nodeA.elevate(request, "password", "s3cret", null);
        topic.failSends();

        assertEquals(RevocationReach.THIS_NODE_ONLY, nodeA.revokeAll().getReach());

        assertFalse(isElevatedOn(nodeA));
        assertTrue(audit.lines().contains("WARN sudo: REVOKED_ALL via=command node=node-a every elevation of this node"
                + " is ended; the other nodes were not told"));
    }

    @Test
    public void anElevationEndedOnANodeThatCannotPublishLeavesALineWithNoOtherNodeTold() {
        nodeA.elevate(request, "password", "s3cret", null);
        topic.failSends();
        // The first failure is audited by the cluster; a later end finds the node failing already.
        clusters.get("node-a").publish(ClusterMessage.sync("node-a"));
        int before = audit.lines().size();

        nodeA.drop(request);

        List<String> lines = audit.lines().subList(before, audit.lines().size());
        assertEquals(lines.toString(), List.of("WARN sudo: ENDED_NOT_ANNOUNCED path=" + ALICE_PATH + " target="
                + ROOT_PATH + " the other nodes have not heard that this elevation ended",
                "INFO sudo: DROPPED user=alice ip=192.0.2.10"), lines);
    }

    @Test
    public void anElevationEndedOnAClusterNodeWithNoConnectionLeavesALineForEachEnd() {
        nodeA.elevate(request, "password", "s3cret", null);
        clusters.get("node-a").unbindTopic(topic);
        assertFalse("the node has no connection", clusters.get("node-a").isActive());
        assertTrue("the cluster is on", clusters.get("node-a").isClusterOn());
        int before = audit.lines().size();

        nodeA.drop(request);

        List<String> lines = audit.lines().subList(before, audit.lines().size());
        assertEquals(lines.toString(), 1, lines.stream().filter(line -> line.startsWith("WARN sudo: ENDED_NOT_ANNOUNCED path="
                + ALICE_PATH + " target=" + ROOT_PATH + " ")).count());
    }

    @Test
    public void anElevationEndedOnASingleServerWritesNoLineAboutAnAnnouncement() {
        SudoCluster single = new SudoCluster();
        single.setRole(FakeTopic.role(null, true));
        ElevationService alone = new ElevationService();
        alone.setClock(() -> now);
        alone.setUserManager(userManager);
        alone.setGroupManager(mock(JahiaGroupManagerService.class));
        alone.addVerifier(passwordVerifier);
        alone.setCluster(single);
        alone.activate(settings());
        assertTrue(alone.elevate(request, "password", "s3cret", null).isSuccess());
        int before = audit.lines().size();

        alone.drop(request);

        assertTrue(audit.lines().toString(), audit.lines().subList(before, audit.lines().size()).stream()
                .noneMatch(line -> line.contains("ENDED_NOT_ANNOUNCED")));
    }

    @Test
    public void anElevationEndedWhileTheMessagesLeaveWritesNoLineAboutAFailedAnnouncement() {
        nodeA.elevate(request, "password", "s3cret", null);
        int before = audit.lines().size();

        nodeA.drop(request);

        assertTrue(audit.lines().toString(), audit.lines().subList(before, audit.lines().size()).stream()
                .noneMatch(line -> line.contains("ENDED_NOT_ANNOUNCED")));
    }

    @Test
    public void aNodeThatComesBackTellsTheEpochThatTheOthersMissed() {
        nodeA.elevate(request, "password", "s3cret", null);
        topic.hold();
        nodeB.revokeAll();
        // Node B was cut off: its message is lost.
        topic.dropHeld();
        assertTrue("node A did not hear of the revocation", isElevatedOn(nodeA));

        SudoCluster clusterOfB = clusters.get("node-b");
        clusterOfB.unbindTopic(topic);
        clusterOfB.bindTopic(topic);

        assertFalse(isElevatedOn(nodeA));
    }

    // ---------------------------------------------------------------- a node that cannot hear the others

    @Test
    public void aNodeThatCannotListenHonoursNoElevationAndGrantsNone() {
        nodeA.elevate(request, "password", "s3cret", null);

        clusters.get("node-b").unbindTopic(topic);

        assertFalse("node B would not hear a revocation", isElevatedOn(nodeB));
        assertTrue("the elevation is kept for the nodes that can hear", sessionAttributes.containsKey(ATTR));
        assertEquals(ElevationError.CLUSTER_UNAVAILABLE, nodeB.elevate(request, "password", "s3cret", null).getError());
        assertTrue(isElevatedOn(nodeA));
    }

    @Test
    public void aNodeThatCanListenAgainHonoursTheElevationsAgain() {
        nodeA.elevate(request, "password", "s3cret", null);
        SudoCluster clusterOfB = clusters.get("node-b");
        clusterOfB.unbindTopic(topic);
        // Node A answers the question of a node at most once in this interval.
        now += Revocation.SYNC_REPLY_INTERVAL_MILLIS;

        clusterOfB.bindTopic(topic);

        assertTrue(isElevatedOn(nodeB));
    }

    @Test
    public void aNodeThatStartsHonoursNoElevationBeforeTheOthersAnsweredIt() throws IOException {
        nodeA.elevate(request, "password", "s3cret", null);
        topic.hold();

        ElevationService nodeC = start("node-c", false, folder.newFolder("node-c").toPath()
                .resolve(RevocationStore.FILE_NAME), settings());

        assertFalse(isElevatedOn(nodeC));
        topic.deliverHeld();
        assertTrue(isElevatedOn(nodeC));
    }

    @Test
    public void theLoginOfRootIsNotDeniedWhileNoElevationCanReachRoot() {
        // With deny, root is reached through an elevation only: a node that grants none must not lock root out.
        nodeB.configure(settings("rootLogin", "deny"));
        assertTrue(nodeB.getRootLogin().isDenied());

        clusters.get("node-b").unbindTopic(topic);

        assertFalse(nodeB.getRootLogin().isDenied());
        assertTrue("the settings stay as they are", nodeB.getSettings().getRootLogin().isDenied());
    }

    private static final String SUSPENDED = " every elevation is suspended on this node until it hears the other"
            + " nodes again";

    @Test
    public void aNodeThatCannotListenKeepsDenyWithItsAllowedAddresses() {
        // Root can still sign in from an allowed address: nobody is locked out, so deny stays.
        nodeB.configure(settings("rootLogin", "deny", "rootLogin.allowedIps", "10.0.0.0/24"));

        clusters.get("node-b").unbindTopic(topic);

        assertEquals(ClusterState.UNAVAILABLE, nodeB.getClusterState());
        assertTrue(nodeB.getRootLogin().isDenied());
        assertEquals(List.of("10.0.0.0/24"), nodeB.getRootLogin().getAllowedIps().getEntries());
        assertTrue(audit.lines().toString(), audit.lines().contains(
                "WARN sudo: CLUSTER_UNAVAILABLE reason=NO_TOPIC_SERVICE root-login=deny-kept" + SUSPENDED));
    }

    @Test
    public void aNodeThatCannotListenOpensTheLoginOfRootOnlyForDenyWithNoAllowedAddressAndSaysSo() {
        nodeB.configure(settings("rootLogin", "deny"));

        clusters.get("node-b").unbindTopic(topic);

        assertFalse(nodeB.getRootLogin().isDenied());
        assertTrue(audit.lines().toString(), audit.lines().contains(
                "WARN sudo: CLUSTER_UNAVAILABLE reason=NO_TOPIC_SERVICE root-login=open-while-unavailable" + SUSPENDED));
    }

    @Test
    public void aNodeThatCannotListenWhereRootMaySignInSaysSo() {
        clusters.get("node-b").unbindTopic(topic);

        assertTrue(audit.lines().toString(), audit.lines().contains(
                "WARN sudo: CLUSTER_UNAVAILABLE reason=NO_TOPIC_SERVICE root-login=allowed" + SUSPENDED));
    }

    @Test
    public void aMessageThatCannotLeaveSuspendsTheElevationsAtOnceAndOpensRootOnlyWhenTheFailuresLast() {
        // A change of the settings ends every elevation: the elevation comes after it.
        nodeB.configure(settings("rootLogin", "deny"));
        nodeA.configure(settings("rootLogin", "deny"));
        nodeA.elevate(request, "password", "s3cret", null);
        SudoCluster clusterOfB = clusters.get("node-b");
        topic.failSends();

        clusterOfB.publish(ClusterMessage.sync("node-b"));

        assertFalse("fail closed at the first failure", isElevatedOn(nodeB));
        assertEquals(ClusterState.STARTING, nodeB.getClusterState());
        assertTrue("one failure does not open the login of root", nodeB.getRootLogin().isDenied());
        for (long waited = 0; waited < SudoCluster.SEND_FAILURE_GRACE_MILLIS - SudoCluster.TICK_MILLIS;
                waited += SudoCluster.TICK_MILLIS) {
            now += SudoCluster.TICK_MILLIS;
            clusterOfB.tick();
            assertEquals(ClusterState.STARTING, nodeB.getClusterState());
        }
        now += SudoCluster.TICK_MILLIS;
        clusterOfB.tick();
        assertEquals("the failures lasted: the node cannot send", ClusterState.UNAVAILABLE, nodeB.getClusterState());
        assertFalse(nodeB.getRootLogin().isDenied());
        assertTrue(audit.lines().toString(), audit.lines().contains(
                "WARN sudo: CLUSTER_UNAVAILABLE reason=SEND_FAILED root-login=open-while-unavailable" + SUSPENDED));
    }

    @Test
    public void aMessageThatLeavesAgainWithinTheGraceKeepsDenyAndHonoursTheElevationsAgain() {
        // A change of the settings ends every elevation: the elevation comes after it.
        nodeB.configure(settings("rootLogin", "deny"));
        nodeA.configure(settings("rootLogin", "deny"));
        nodeA.elevate(request, "password", "s3cret", null);
        SudoCluster clusterOfB = clusters.get("node-b");
        topic.failSends();
        clusterOfB.publish(ClusterMessage.sync("node-b"));
        now += Revocation.SYNC_REPLY_INTERVAL_MILLIS;

        topic.healSends();
        clusterOfB.tick();

        assertEquals(ClusterState.READY, nodeB.getClusterState());
        assertTrue(isElevatedOn(nodeB));
        assertTrue(nodeB.getRootLogin().isDenied());
        assertTrue(audit.lines().toString(), audit.lines().stream().noneMatch(line -> line.contains("CLUSTER_UNAVAILABLE")));
    }

    // ---------------------------------------------------------------- the timer

    @Test
    public void aRevocationThatANodeMissedReachesItWithTheTimerOfTheOtherNode() {
        nodeA.elevate(request, "password", "s3cret", null);
        topic.hold();
        nodeB.revokeAll();
        topic.dropHeld();
        assertTrue("node A did not hear of the revocation", isElevatedOn(nodeA));

        now += SudoCluster.HEARTBEAT_MILLIS;
        clusters.get("node-b").tick();

        assertFalse(isElevatedOn(nodeA));
    }

    @Test
    public void aTimerThatChangesNothingWritesNoAuditLine() {
        int before = topic.sent().size();
        int linesBefore = audit.lines().size();
        now += SudoCluster.HEARTBEAT_MILLIS;

        clusters.get("node-a").tick();
        clusters.get("node-b").tick();

        assertEquals("one small message for each node", before + 2, topic.sent().size());
        assertEquals(List.of(), audit.lines().subList(linesBefore, audit.lines().size()));
    }

    // ---------------------------------------------------------------- what revoke-all reports

    @Test
    public void aRevocationNamesTheNodesThatAcknowledgedItAndTheNodesThatDidNot() {
        topic.deliver(ClusterMessage.sync("node-c").encode());

        RevocationReport report = nodeA.revokeAll();

        assertEquals(RevocationReach.EVERY_NODE, report.getReach());
        assertTrue(report.isKept());
        assertEquals(List.of("node-b"), report.getAcknowledged());
        assertEquals("node C was heard but did not answer", List.of("node-c"), report.getSilent());
    }

    @Test
    public void aRevocationWhoseStateCannotBeKeptSaysSo() {
        nodeA.setRevocationStore(new RevocationStore(new KarafDataFile(storeOfA)) {
            @Override
            void write(Kept state) throws IOException {
                throw new IOException("disk full");
            }
        });

        RevocationReport report = nodeA.revokeAll();

        assertFalse(report.isKept());
        assertTrue(audit.lines().toString(), audit.lines().contains("WARN sudo: REVOKED_ALL via=command node=node-a"
                + " every elevation is ended; the other nodes are told acknowledged=[node-b] silent=[] kept=false"));
    }

    // ---------------------------------------------------------------- what messages can cost

    @Test
    public void manyFailuresOfAnotherNodeWriteABoundedNumberOfAuditLines() {
        for (int i = 0; i < 100; i++) {
            topic.deliver(ClusterMessage.failure("node-x", "/users/x/user" + i).encode());
        }
        now += 60_000L;
        topic.deliver(ClusterMessage.failure("node-x", "/users/x/last").encode());

        List<String> counted = new ArrayList<>();
        audit.lines().stream().filter(line -> line.contains("PROOF_FAILURE_COUNTED")).forEach(counted::add);
        assertTrue("at most 11 lines on each of the two nodes: " + counted, counted.size() <= 2 * (10 + 1));
        assertTrue(counted.toString(), counted.get(counted.size() - 1).endsWith(" silenced=90"));
    }

    @Test
    public void manyEpochsOfAnotherNodeWriteTheStateAtABoundedRateAndEndElevationsWithFewLines() throws IOException {
        int[] writes = {0};
        nodeA.setRevocationStore(new RevocationStore(new KarafDataFile(storeOfA)) {
            @Override
            void write(Kept state) throws IOException {
                writes[0]++;
                super.write(state);
            }
        });

        for (int i = 1; i <= 100; i++) {
            topic.deliver(ClusterMessage.epoch("node-x", now + i, EpochReason.SETTINGS).encode());
        }
        assertTrue("writes: " + writes[0], writes[0] <= 1);
        now += 1_000L;
        clusters.get("node-a").tick();

        assertEquals("the last epoch is kept", now - 1_000L + 100L,
                new RevocationStore(new KarafDataFile(storeOfA)).read().orElseThrow().getEpoch());
        long ended = audit.lines().stream().filter(line -> line.contains("ELEVATIONS_ENDED via=cluster")
                && line.contains("node=node-x")).count();
        assertTrue("lines: " + ended, ended <= 2 * 10);
    }

    @Test
    public void theAnswersToNodesThatStartAreBoundedForTheWholeNode() {
        int before = topic.sent().size();

        for (int i = 0; i < 50; i++) {
            topic.deliver(ClusterMessage.sync("node-x" + i).encode());
        }

        assertTrue("answers: " + (topic.sent().size() - before),
                topic.sent().size() - before <= 2 * Revocation.MAX_SYNC_REPLIES_PER_SECOND);
    }
}
