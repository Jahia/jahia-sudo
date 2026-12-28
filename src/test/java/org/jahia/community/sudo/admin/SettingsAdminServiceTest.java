package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.audit.PostedEvents;
import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.community.sudo.cluster.ClusterState;
import org.jahia.community.sudo.cluster.SudoCluster;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.ArgumentCaptor;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SettingsAdminServiceTest {

    private static final String FILE_KEY = "felix.fileinstall.filename";
    private static final RuleForm ADMINS = new RuleForm("admins", List.of("alice"), List.of(), "root", List.of("password"));

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private MemoryStore store;
    private AccessCheck access;
    private MailGateway mail;
    private HttpServletRequest request;
    private SettingsAdminService service;
    private AuditTrail audit;
    /** The file of the configuration: a file that the module can read, as in karaf/etc. */
    private String file;

    /** A ConfigurationAdmin in memory: an update reaches the component at once, as a new configuration. */
    private final class MemoryStore implements SettingsStore {
        private Map<String, String> properties = new TreeMap<>();
        private boolean fileBacked = true;
        private java.util.Set<String> placeholderKeys = java.util.Set.of();
        private int writes;
        private IOException failure;

        @Override
        public StoredConfiguration read() {
            return new StoredConfiguration(properties, fileBacked, placeholderKeys);
        }

        @Override
        public void write(Map<String, String> newProperties) throws IOException {
            if (failure != null) {
                throw failure;
            }
            writes++;
            properties = new TreeMap<>(newProperties);
            service.modified(new HashMap<>(newProperties));
        }

        /** An edit of the file, which Felix FileInstall delivers. */
        void editFile(Map<String, String> newProperties) {
            properties = new TreeMap<>(newProperties);
            service.modified(new HashMap<>(newProperties));
        }
    }

    @Before
    public void setUp() throws IOException {
        file = folder.newFile("org.jahia.community.sudo.cfg").toURI().toString();
        store = new MemoryStore();
        store.properties.putAll(Map.of(FILE_KEY, file, "enabled", "true", "rule.admins.users", "alice",
                "custom.key", "kept"));
        access = mock(AccessCheck.class);
        when(access.isAllowed()).thenReturn(true);
        when(access.currentUserName()).thenReturn("root");
        mail = mock(MailGateway.class);
        when(mail.isEnabled()).thenReturn(true);
        when(mail.send(any(), any(), anyString(), anyString())).thenReturn(true);
        request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("192.0.2.10");
        service = new SettingsAdminService();
        service.setStore(store);
        service.setAccessCheck(access);
        service.activate(new HashMap<>(store.properties));
        service.setNotifier(new ChangeNotifier(mail, new ServerIdentity("host", null), (task, delayMillis) -> task.run()));
        audit = AuditTrail.open();
    }

    @After
    public void tearDown() {
        audit.close();
        service.deactivate();
    }

    private String revision() throws IOException {
        return service.read(request).getRevision();
    }

    private SaveOutcome save(SettingsForm.Builder form, Confirmation... confirmed) throws IOException {
        EnumSet<Confirmation> set = EnumSet.noneOf(Confirmation.class);
        set.addAll(List.of(confirmed));
        return service.save(request, new SaveRequest(form.build(), revision(), set));
    }

    private static SettingsForm.Builder form() {
        return SettingsForm.builder().rules(List.of(ADMINS));
    }

    @Test
    public void readsTheValuesTheWarningsAndTheStateOfTheConfiguration() throws IOException {
        store.properties.put("elevation.durationSeconds", "5");

        SettingsView view = service.read(request);

        // The value of the file, with the warning on its field: the page never shows another value instead.
        assertEquals(Integer.valueOf(5), view.getForm().getDurationSeconds());
        assertEquals("alice", view.getForm().getRules().get(0).getUsers().get(0));
        assertEquals("elevation.durationSeconds", view.getWarnings().get(0).getField());
        assertEquals(ConfigProperties.revision(store.properties), view.getRevision());
        assertTrue(view.isFileBacked());
        assertEquals(NotificationStatus.READY, view.getNotificationStatus());
    }

    @Test
    public void refusesToReadWithoutThePermissionAndRevealsNothing() {
        when(access.isAllowed()).thenReturn(false);
        when(access.currentUserName()).thenReturn("bob");

        SettingsAccessDeniedException refused = assertThrows(SettingsAccessDeniedException.class,
                () -> service.read(request));

        assertEquals("Access denied", refused.getMessage());
        assertEquals(List.of("WARN sudo: SETTINGS_READ_REFUSED reason=FORBIDDEN user=bob ip=192.0.2.10"), audit.lines());
    }

    @Test
    public void refusesToSaveWithoutThePermissionAndWritesNothing() {
        when(access.isAllowed()).thenReturn(false);
        when(access.currentUserName()).thenReturn("bob");
        SaveRequest save = new SaveRequest(form().durationSeconds(60).build(), "any", Collections.emptySet());

        assertThrows(SettingsAccessDeniedException.class, () -> service.save(request, save));

        assertEquals(0, store.writes);
        assertEquals(List.of("WARN sudo: SETTINGS_SAVE_REFUSED reason=FORBIDDEN user=bob ip=192.0.2.10"), audit.lines());
    }

    @Test
    public void postsARefusalOfTheSettings() {
        PostedEvents posted = new PostedEvents();
        service.setSecurityEvents(posted.on(System::currentTimeMillis));
        when(access.isAllowed()).thenReturn(false);
        when(access.currentUserName()).thenReturn("bob");

        assertThrows(SettingsAccessDeniedException.class, () -> service.read(request));

        assertEquals(List.of("SUDO_SETTINGS_REFUSED"), posted.types());
        assertEquals("bob", posted.last().get("actor"));
        assertEquals("READ", posted.last().get("operation"));
        assertEquals("denied", posted.last().get("outcome"));
    }

    @Test
    public void savesTheFormIntoTheConfigurationOfItsFile() throws IOException {
        SaveOutcome outcome = save(form().durationSeconds(60));

        assertEquals(SaveOutcome.Status.SAVED, outcome.getStatus());
        assertTrue("the module read it before the answer", outcome.isApplied());
        assertEquals("60", store.properties.get("elevation.durationSeconds"));
        assertEquals(file, store.properties.get(FILE_KEY));
        assertEquals("kept", store.properties.get("custom.key"));
        assertEquals(ConfigProperties.revision(store.properties), outcome.getRevision());
    }

    @Test
    public void aSaveIsAuditedOnceWithTheRealUserAndTheNamesOfTheKeys() throws IOException {
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_REAL_USER)).thenReturn("alice");

        save(form().durationSeconds(60).maxAttempts(5));

        assertEquals(List.of("INFO sudo: SETTINGS_CHANGED via=page user=alice"
                        + " keys=[elevation.durationSeconds, elevation.maxAttempts]",
                "INFO sudo: NOTIFICATION_SENT keys=[elevation.durationSeconds, elevation.maxAttempts]"),
                audit.lines());
        verify(mail, times(1)).send(any(), any(), anyString(), anyString());
    }

    @Test
    public void aChangeOfTheFileIsAuditedWithNoAuthorAndSendsAMail() {
        Map<String, String> edited = new TreeMap<>(store.properties);
        edited.put("enabled", "false");

        store.editFile(edited);

        assertEquals("INFO sudo: SETTINGS_CHANGED via=file user=- keys=[enabled]", audit.lines().get(0));
        verify(mail, times(1)).send(any(), any(), anyString(), anyString());
    }

    @Test
    public void theFirstReadingAfterAStartSendsNoMail() {
        SettingsAdminService started = new SettingsAdminService();
        started.setNotifier(new ChangeNotifier(mail, new ServerIdentity("host", null), (task, delayMillis) -> task.run()));

        started.activate(new HashMap<>(store.properties));

        verify(mail, never()).send(any(), any(), anyString(), anyString());
        assertTrue(audit.lines().isEmpty());
        started.deactivate();
    }

    @Test
    public void refusesASaveOfAnOlderRevision() throws IOException {
        String read = revision();
        Map<String, String> edited = new TreeMap<>(store.properties);
        edited.put("elevation.maxAttempts", "4");
        store.editFile(edited);
        audit.lines();

        SaveOutcome outcome = service.save(request, new SaveRequest(form().durationSeconds(60).build(), read,
                Collections.emptySet()));

        assertEquals(SaveOutcome.Status.CONFLICT, outcome.getStatus());
        assertEquals(ConfigProperties.revision(store.properties), outcome.getRevision());
        assertEquals("4", store.properties.get("elevation.maxAttempts"));
        assertTrue(audit.lines().contains("WARN sudo: SETTINGS_SAVE_REFUSED reason=CONFLICT user=root ip=192.0.2.10"));
    }

    @Test
    public void refusesAnInvalidFormWithTheFieldsAndWritesNothing() throws IOException {
        SaveOutcome outcome = save(form().durationSeconds(5));

        assertEquals(SaveOutcome.Status.INVALID, outcome.getStatus());
        assertEquals("elevation.durationSeconds", outcome.getErrors().get(0).getField());
        assertEquals("OUT_OF_RANGE", outcome.getErrors().get(0).getCode());
        assertEquals(0, store.writes);
        assertEquals(List.of("WARN sudo: SETTINGS_SAVE_REFUSED reason=INVALID user=root ip=192.0.2.10"
                + " fields=[elevation.durationSeconds:OUT_OF_RANGE]"), audit.lines());
    }

    @Test
    public void asksForAConfirmationBeforeItSavesARiskyChange() throws IOException {
        SaveOutcome outcome = save(form().rootLoginMode("deny"));

        assertEquals(SaveOutcome.Status.CONFIRMATION_REQUIRED, outcome.getStatus());
        assertEquals(EnumSet.of(Confirmation.ROOT_LOGIN_DENY), outcome.getConfirmations());
        assertEquals(0, store.writes);

        SaveOutcome confirmed = save(form().rootLoginMode("deny"), Confirmation.ROOT_LOGIN_DENY);
        assertEquals(SaveOutcome.Status.SAVED, confirmed.getStatus());
        assertEquals("deny", store.properties.get("rootLogin"));
    }

    @Test
    public void aSaveThatLeavesNoRuleNeedsItsConfirmation() throws IOException {
        assertEquals(SaveOutcome.Status.CONFIRMATION_REQUIRED, save(SettingsForm.builder()).getStatus());

        assertEquals(SaveOutcome.Status.SAVED, save(SettingsForm.builder(), Confirmation.NO_RULE).getStatus());
        assertNull(store.properties.get("rule.admins.users"));
    }

    @Test
    public void aFormWithTheValuesOfTheFileWritesNothing() throws IOException {
        SaveOutcome outcome = save(form());

        assertEquals(SaveOutcome.Status.UNCHANGED, outcome.getStatus());
        assertTrue(outcome.isSuccess());
        assertEquals(0, store.writes);
    }

    @Test
    public void aStoreThatFailsGivesAFailureAndNoChange() throws IOException {
        store.failure = new IOException("disk full");

        SaveOutcome outcome = save(form().durationSeconds(60));

        assertEquals(SaveOutcome.Status.FAILED, outcome.getStatus());
        assertFalse(outcome.isSuccess());
        assertTrue(audit.lines().contains("WARN sudo: SETTINGS_SAVE_REFUSED reason=FAILED user=root ip=192.0.2.10"));
    }

    @Test
    public void tellsWhenTheConfigurationHasNoFile() throws IOException {
        store.fileBacked = false;

        assertFalse(service.read(request).isFileBacked());
        assertFalse(service.isFileBacked());
    }

    @Test
    public void tellsWhenNoMailCanBeSent() throws IOException {
        when(mail.isEnabled()).thenReturn(false);

        assertEquals(NotificationStatus.MAIL_NOT_CONFIGURED, service.read(request).getNotificationStatus());
        assertEquals(NotificationStatus.MAIL_NOT_CONFIGURED, service.notificationStatus());
    }

    @Test
    public void tellsThePageWhenThisNodeCannotHearTheOtherNodes() throws IOException {
        assertEquals(ClusterState.SINGLE_SERVER, service.read(request).getClusterState());
        SudoCluster cluster = mock(SudoCluster.class);
        when(cluster.state()).thenReturn(ClusterState.UNAVAILABLE);
        service.setCluster(cluster);

        assertEquals(ClusterState.UNAVAILABLE, service.read(request).getClusterState());
    }

    private SettingsAdminService startedWith(SettingsSnapshot snapshot) {
        SettingsAdminService started = new SettingsAdminService();
        started.setSnapshot(snapshot);
        started.setNotifier(new ChangeNotifier(mail, new ServerIdentity("host", null), (task, delayMillis) -> task.run()));
        started.activate(new HashMap<>(store.properties));
        return started;
    }

    // ---------------------------------------------------------------- a fresh installation

    /** What the module extender installs on a first installation: the default file, with the keys that it ships. */
    private Map<String, String> shippedFile() {
        Map<String, String> shipped = new TreeMap<>();
        shipped.put(FILE_KEY, file);
        shipped.put("enabled", "true");
        shipped.put("elevation.durationSeconds", "900");
        shipped.put("elevation.maxAttempts", "5");
        return shipped;
    }

    /** A module that starts on a fresh installation: no configuration yet, and no snapshot. */
    private SettingsAdminService startedOnAFreshInstallation(SettingsSnapshot snapshot) {
        SettingsAdminService started = new SettingsAdminService();
        started.setSnapshot(snapshot);
        started.setNotifier(new ChangeNotifier(mail, new ServerIdentity("host", null), (task, delayMillis) -> task.run()));
        started.activate(new HashMap<>(Map.of("component.name", "x", "service.pid", "org.jahia.community.sudo")));
        return started;
    }

    @Test
    public void theFirstFileOfAFreshInstallationIsTheStartAndNotAChange() throws IOException {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("fresh.properties"));
        SettingsAdminService started = startedOnAFreshInstallation(snapshot);

        started.modified(new HashMap<>(shippedFile()));

        assertTrue(audit.lines().toString(), audit.lines().isEmpty());
        verify(mail, never()).send(any(), any(), anyString(), anyString());
        assertEquals("the next start compares with what was shipped", Optional.of(Map.of("enabled", "true",
                "elevation.durationSeconds", "900", "elevation.maxAttempts", "5")), snapshot.read());
        started.deactivate();
    }

    @Test
    public void aStartWithNoKeyButWithASnapshotOfAnEarlierRunReportsTheNextFileAsAChange() throws IOException {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("earlier.properties"));
        snapshot.write(ConfigProperties.known(shippedFile()));
        SettingsAdminService started = startedOnAFreshInstallation(snapshot);
        int atStart = audit.lines().size();

        started.modified(new HashMap<>(shippedFile()));

        List<String> after = audit.lines().subList(atStart, audit.lines().size());
        assertEquals(after.toString(), "INFO sudo: SETTINGS_CHANGED via=file user=- keys=["
                + "elevation.durationSeconds, elevation.maxAttempts, enabled]", after.get(0));
        verify(mail, times(2)).send(any(), any(), eq(ChangeMail.SUBJECT), anyString());
        started.deactivate();
    }

    @Test
    public void aSnapshotThatCannotBeReadCountsAsNoSnapshotSoTheFirstFileIsTheStart() throws IOException {
        Path notAFile = folder.newFolder("unreadable.properties").toPath();
        SettingsAdminService started = startedOnAFreshInstallation(new SettingsSnapshot(notAFile));
        List<String> atStart = List.copyOf(audit.lines());

        started.modified(new HashMap<>(shippedFile()));

        assertEquals("the read and the write of the snapshot failed, and nothing else was written", 2, atStart.size());
        assertTrue(atStart.get(0), atStart.get(0).startsWith("WARN sudo: SETTINGS_SNAPSHOT_FAILED operation=read "));
        assertTrue(audit.lines().toString(), audit.lines().stream().noneMatch(line -> line.contains("SETTINGS_CHANGED")));
        verify(mail, never()).send(any(), any(), anyString(), anyString());
        started.deactivate();
    }

    @Test
    public void aKarafWithNoDataFolderCountsAsNoSnapshotAtEachStart() {
        SettingsSnapshot none = new SettingsSnapshot((Path) null);
        SettingsAdminService started = startedOnAFreshInstallation(none);

        started.modified(new HashMap<>(shippedFile()));

        assertTrue(audit.lines().toString(), audit.lines().isEmpty());
        verify(mail, never()).send(any(), any(), anyString(), anyString());
        started.deactivate();
    }

    @Test
    public void aChangeAfterTheFirstFileOfAFreshInstallationIsReported() {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("fresh.properties"));
        SettingsAdminService started = startedOnAFreshInstallation(snapshot);
        started.modified(new HashMap<>(shippedFile()));
        Map<String, String> edited = shippedFile();
        edited.put("elevation.maxAttempts", "3");

        started.modified(new HashMap<>(edited));

        assertEquals(List.of("INFO sudo: SETTINGS_CHANGED via=file user=- keys=[elevation.maxAttempts]",
                "INFO sudo: NOTIFICATION_SENT keys=[elevation.maxAttempts]"), audit.lines());
        started.deactivate();
    }

    @Test
    public void theRemovalOfTheFileAndItsNextDeliveryAreBothReported() {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("fresh.properties"));
        SettingsAdminService started = startedOnAFreshInstallation(snapshot);
        started.modified(new HashMap<>(shippedFile()));

        started.modified(new HashMap<>(Map.of(FILE_KEY, file)));
        started.modified(new HashMap<>(shippedFile()));

        List<String> lines = audit.lines();
        assertEquals(lines.toString(), 4, lines.size());
        assertTrue(lines.get(0), lines.get(0).startsWith("INFO sudo: SETTINGS_CHANGED via=file user=- keys=["));
        assertTrue(lines.get(0), lines.get(0).contains(" removed=["));
        assertTrue(lines.get(2), lines.get(2).startsWith("INFO sudo: SETTINGS_CHANGED via=file user=- keys=["));
        assertFalse(lines.get(2), lines.get(2).contains(" removed="));
        started.deactivate();
    }

    @Test
    public void aRestartWithAFileThenAChangeIsReported() throws IOException {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("restart.properties"));
        snapshot.write(ConfigProperties.known(shippedFile()));
        SettingsAdminService started = new SettingsAdminService();
        started.setSnapshot(snapshot);
        started.setNotifier(new ChangeNotifier(mail, new ServerIdentity("host", null), (task, delayMillis) -> task.run()));
        started.activate(new HashMap<>(shippedFile()));
        Map<String, String> edited = shippedFile();
        edited.put("elevation.maxAttempts", "3");

        started.modified(new HashMap<>(edited));

        assertEquals(List.of("INFO sudo: SETTINGS_CHANGED via=file user=- keys=[elevation.maxAttempts]",
                "INFO sudo: NOTIFICATION_SENT keys=[elevation.maxAttempts]"), audit.lines());
        started.deactivate();
    }

    @Test
    public void aChangeMadeWhileTheModuleWasNotRunningIsAuditedAndMailedAtTheStart() throws IOException {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("snapshot.properties"));
        snapshot.write(Map.of("enabled", "true"));

        SettingsAdminService started = startedWith(snapshot);

        assertEquals(List.of("INFO sudo: SETTINGS_CHANGED via=offline user=- keys=[rule.admins.users]",
                "INFO sudo: NOTIFICATION_SENT keys=[rule.admins.users]"), audit.lines());
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mail).send(any(), any(), eq(ChangeMail.SUBJECT), body.capture());
        assertTrue(body.getValue(), body.getValue().contains(
                "Origin: file, changed while the module was not running, author unknown\n"));
        assertTrue(body.getValue(), body.getValue().contains("- rule.admins.users: (not set: the module uses its default, no user) -> alice\n"));
        assertEquals(Optional.of(Map.of("enabled", "true", "rule.admins.users", "alice")), snapshot.read());
        started.deactivate();
    }

    @Test
    public void theFirstStartKeepsASnapshotAndSendsNoMail() throws IOException {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("snapshot.properties"));

        SettingsAdminService started = startedWith(snapshot);

        verify(mail, never()).send(any(), any(), anyString(), anyString());
        assertTrue(audit.lines().isEmpty());
        assertEquals(Optional.of(Map.of("enabled", "true", "rule.admins.users", "alice")), snapshot.read());
        started.deactivate();
    }

    @Test
    public void aStartWithTheSameSettingsSendsNoMail() throws IOException {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("snapshot.properties"));
        snapshot.write(Map.of("enabled", "true", "rule.admins.users", "alice"));

        startedWith(snapshot).deactivate();

        verify(mail, never()).send(any(), any(), anyString(), anyString());
        assertTrue(audit.lines().isEmpty());
    }

    @Test
    public void aSnapshotThatCannotBeReadOrWrittenIsAWarningOnly() throws IOException {
        Path notAFile = folder.newFolder("snapshot.properties").toPath();

        SettingsAdminService started = startedWith(new SettingsSnapshot(notAFile));

        List<String> lines = audit.lines();
        assertEquals(lines.toString(), 2, lines.size());
        assertTrue(lines.get(0), lines.get(0).startsWith("WARN sudo: SETTINGS_SNAPSHOT_FAILED operation=read reason="));
        assertTrue(lines.get(1), lines.get(1).startsWith("WARN sudo: SETTINGS_SNAPSHOT_FAILED operation=write reason="));
        verify(mail, never()).send(any(), any(), anyString(), anyString());
        started.deactivate();
    }

    @Test
    public void eachChangeUpdatesTheSnapshot() throws IOException {
        SettingsSnapshot snapshot = new SettingsSnapshot(folder.getRoot().toPath().resolve("snapshot.properties"));
        SettingsAdminService started = startedWith(snapshot);
        Map<String, String> edited = new TreeMap<>(store.properties);
        edited.put("enabled", "false");

        started.modified(new HashMap<>(edited));

        assertEquals(Optional.of(Map.of("enabled", "false", "rule.admins.users", "alice")), snapshot.read());
        assertTrue(Files.exists(folder.getRoot().toPath().resolve("snapshot.properties")));
        started.deactivate();
    }

    @Test
    public void theAuditOfAChangeSaysHowManyKeysItLeavesOut() {
        Map<String, String> edited = new TreeMap<>(store.properties);
        for (int i = 0; i < 30; i++) {
            edited.put("rule.platform-emergency-access-" + i + ".users", "bob");
        }

        store.editFile(edited);

        String line = audit.lines().get(0);
        assertTrue(line, line.startsWith("INFO sudo: SETTINGS_CHANGED via=file user=- keys=[rule.platform"));
        assertTrue(line, line.matches(".*, \\(\\+\\d+ more\\)]$"));
    }

    // ---------------------------------------------------------------- C2-5: input that cannot be read

    @Test
    public void anInputThatCannotBeReadIsRefusedForAccessFirstToAUserWithoutThePermission() {
        when(access.isAllowed()).thenReturn(false);
        when(access.currentUserName()).thenReturn("bob");
        boolean[] read = {false};
        SaveInput malformed = () -> {
            read[0] = true;
            throw new InvalidInputException("removeKeys", "An item of the list is null");
        };

        assertThrows(SettingsAccessDeniedException.class, () -> service.save(request, malformed));

        assertFalse("the input is not read before the access check", read[0]);
        assertEquals(List.of("WARN sudo: SETTINGS_SAVE_REFUSED reason=FORBIDDEN user=bob ip=192.0.2.10"), audit.lines());
    }

    @Test
    public void anInputThatCannotBeReadIsInvalidForAUserWithThePermission() {
        SaveInput malformed = () -> {
            throw new InvalidInputException("removeKeys", "An item of the list is null");
        };

        SaveOutcome outcome = service.save(request, malformed);

        assertEquals(SaveOutcome.Status.INVALID, outcome.getStatus());
        assertEquals("removeKeys INVALID_INPUT", outcome.getErrors().get(0).toString());
        assertEquals(0, store.writes);
        assertEquals(List.of("WARN sudo: SETTINGS_SAVE_REFUSED reason=INVALID user=root ip=192.0.2.10"
                + " fields=[removeKeys:INVALID_INPUT]"), audit.lines());
    }

    // ---------------------------------------------------------------- C2-6: omitted fields and the address of a client

    private static final String HEADER = "rootLogin.clientIpHeader";
    private static final String POSITION = "rootLogin.clientIpPosition";

    /** The file denies root except from one address, read in the header of the proxy. */
    private void denyWithAnAddress() {
        Map<String, String> denied = new TreeMap<>(store.properties);
        denied.put("rootLogin", "deny");
        denied.put("rootLogin.allowedIps", "10.0.0.0/24");
        denied.put(HEADER, "X-Real-IP");
        denied.put("elevation.durationSeconds", "600");
        store.editFile(denied);
    }

    private static SettingsForm.Builder deniedForm() {
        return form().rootLoginMode("deny").allowedIps(List.of("10.0.0.0/24")).durationSeconds(600);
    }

    private SaveOutcome saveOmitting(SettingsForm.Builder form, java.util.Set<FormField> omitted,
            Confirmation... confirmed) throws IOException {
        EnumSet<Confirmation> set = EnumSet.noneOf(Confirmation.class);
        set.addAll(List.of(confirmed));
        return service.save(request, new SaveRequest(form.build(), revision(), set, java.util.Set.of(), omitted));
    }

    @Test
    public void aFieldThatTheApiOmitsKeepsItsStoredValue() throws IOException {
        denyWithAnAddress();

        // The caller sends only what it changes: the header, the duration and the rules are omitted.
        SaveOutcome outcome = saveOmitting(SettingsForm.builder().rootLoginMode("deny")
                        .allowedIps(List.of("10.0.0.0/24")).maxAttempts(5).durationSeconds(null),
                EnumSet.of(FormField.DURATION, FormField.RULES, FormField.CLIENT_IP_HEADER, FormField.CLIENT_IP_POSITION));

        assertEquals(SaveOutcome.Status.SAVED, outcome.getStatus());
        assertEquals("X-Real-IP", store.properties.get(HEADER));
        assertEquals("600", store.properties.get("elevation.durationSeconds"));
        assertEquals("alice", store.properties.get("rule.admins.users"));
        assertEquals("5", store.properties.get("elevation.maxAttempts"));
    }

    @Test
    public void aRemovalOfTheHeaderUnderDenyWithAddressesNeedsAConfirmation() throws IOException {
        denyWithAnAddress();

        SaveOutcome refused = save(deniedForm().clientIpHeader(""));
        SaveOutcome confirmed = save(deniedForm().clientIpHeader(""), Confirmation.CLIENT_ADDRESS);

        assertEquals(SaveOutcome.Status.CONFIRMATION_REQUIRED, refused.getStatus());
        assertEquals(EnumSet.of(Confirmation.CLIENT_ADDRESS), refused.getConfirmations());
        assertEquals(SaveOutcome.Status.SAVED, confirmed.getStatus());
        assertNull(store.properties.get(HEADER));
    }

    @Test
    public void aChangeOfTheHeaderOrOfItsPositionUnderDenyWithAddressesNeedsAConfirmation() throws IOException {
        denyWithAnAddress();

        assertEquals(EnumSet.of(Confirmation.CLIENT_ADDRESS),
                save(deniedForm().clientIpHeader("X-Client-IP")).getConfirmations());
        assertEquals(EnumSet.of(Confirmation.CLIENT_ADDRESS),
                save(deniedForm().clientIpHeader("X-Real-IP").clientIpPosition("first")).getConfirmations());
        assertEquals("the same header, written in another case, reads the same address", SaveOutcome.Status.SAVED,
                save(deniedForm().clientIpHeader("x-real-ip").clientIpPosition("last")).getStatus());
        assertEquals("x-real-ip", store.properties.get(HEADER));
        assertEquals("last", store.properties.get(POSITION));
    }

    private SaveOutcome saveRemoving(SettingsForm.Builder form, String key, Confirmation... confirmed)
            throws IOException {
        EnumSet<Confirmation> set = EnumSet.noneOf(Confirmation.class);
        set.addAll(List.of(confirmed));
        return service.save(request, new SaveRequest(form.build(), revision(), set, java.util.Set.of(key)));
    }

    @Test
    public void aRemovalOfAnEmptyHeaderUnderDenyWithAddressesNeedsAConfirmation() throws IOException {
        // An empty header knows no address: its removal compares the allowed addresses with the peer.
        denyWithAnAddress();
        Map<String, String> emptyHeader = new TreeMap<>(store.properties);
        emptyHeader.put(HEADER, "");
        store.editFile(emptyHeader);

        SaveOutcome refused = saveRemoving(deniedForm().clientIpHeader(""), HEADER);
        SaveOutcome confirmed = saveRemoving(deniedForm().clientIpHeader(""), HEADER, Confirmation.CLIENT_ADDRESS);

        assertEquals(SaveOutcome.Status.CONFIRMATION_REQUIRED, refused.getStatus());
        assertEquals(EnumSet.of(Confirmation.CLIENT_ADDRESS), refused.getConfirmations());
        assertEquals(SaveOutcome.Status.SAVED, confirmed.getStatus());
        assertNull(store.properties.get(HEADER));
    }

    @Test
    public void aPositionTypedOverAnEmptyOneUnderDenyWithAddressesNeedsAConfirmation() throws IOException {
        denyWithAnAddress();
        Map<String, String> emptyPosition = new TreeMap<>(store.properties);
        emptyPosition.put(POSITION, "");
        store.editFile(emptyPosition);

        assertEquals(EnumSet.of(Confirmation.CLIENT_ADDRESS),
                save(deniedForm().clientIpHeader("X-Real-IP").clientIpPosition("last")).getConfirmations());
        assertEquals(EnumSet.of(Confirmation.CLIENT_ADDRESS),
                save(deniedForm().clientIpHeader("X-Real-IP").clientIpPosition("1")).getConfirmations());
        assertEquals(EnumSet.of(Confirmation.CLIENT_ADDRESS),
                saveRemoving(deniedForm().clientIpHeader("X-Real-IP"), POSITION).getConfirmations());
    }

    @Test
    public void aChangeThatKeepsTheComparedAddressNeedsNoConfirmation() throws IOException {
        // The position 1 is the last address, as a missing position is.
        denyWithAnAddress();

        SaveOutcome outcome = save(deniedForm().clientIpHeader(" x-REAL-ip ").clientIpPosition("1"));

        assertEquals(SaveOutcome.Status.SAVED, outcome.getStatus());
    }

    @Test
    public void tellsWhatAnUnavailableNodeDoesWithTheLoginOfRootAsTheModuleReadsIt() throws IOException {
        assertEquals("allowed", service.read(request).getRootLoginWhileUnavailable());

        store.properties.put("rootLogin", "deny");
        assertEquals("open-while-unavailable", service.read(request).getRootLoginWhileUnavailable());

        // An allow-list whose entries the module refuses allows no address: deny is kept.
        store.properties.put("rootLogin.allowedIps", "10.0.0.300");
        assertEquals("deny-kept", service.read(request).getRootLoginWhileUnavailable());
        store.properties.put("rootLogin.allowedIps", "");
        assertEquals("an empty value too", "deny-kept", service.read(request).getRootLoginWhileUnavailable());

        // Deny is ignored while no rule has root as its target: root may sign in.
        store.properties.put("rule.admins.target", "bob");
        assertEquals("allowed", service.read(request).getRootLoginWhileUnavailable());
    }

    @Test
    public void refusesToSaveAnAllowedAddressThatTheModuleRefuses() throws IOException {
        SaveOutcome outcome = save(form().rootLoginMode("deny").allowedIps(List.of("10.0.0.1", "10.0.0.300")),
                Confirmation.ROOT_LOGIN_DENY);

        assertEquals(SaveOutcome.Status.INVALID, outcome.getStatus());
        assertEquals("rootLogin.allowedIps INVALID_ADDRESS", outcome.getErrors().get(0).toString());
        assertNull(store.properties.get("rootLogin.allowedIps"));
    }

    @Test
    public void aChangeOfTheHeaderWhereRootIsNotDeniedWithAddressesNeedsNoConfirmation() throws IOException {
        SaveOutcome outcome = save(form().clientIpHeader("X-Real-IP"));

        assertEquals(SaveOutcome.Status.SAVED, outcome.getStatus());
        assertTrue(outcome.getConfirmations().isEmpty());
    }

    @Test
    public void refusesASaveThatWouldReplaceAPlaceholderOfTheFileAndKeepsItWhenTheValueStays() throws IOException {
        store.properties.put("rule.admins.users", "alice,bob");
        store.placeholderKeys = java.util.Set.of("rule.admins.users");
        RuleForm same = new RuleForm("admins", List.of("alice", "bob"), List.of(), "root", List.of("password"));
        RuleForm changed = new RuleForm("admins", List.of("alice"), List.of(), "root", List.of("password"));

        SaveOutcome refused = save(SettingsForm.builder().rules(List.of(changed)));
        SaveOutcome saved = save(SettingsForm.builder().rules(List.of(same)).durationSeconds(60));

        assertEquals(SaveOutcome.Status.INVALID, refused.getStatus());
        assertEquals("rules.0.users FILE_PLACEHOLDER", refused.getErrors().get(0).toString());
        assertEquals(SaveOutcome.Status.SAVED, saved.getStatus());
        assertEquals("the value that FileInstall resolved, so that it keeps the line", "alice,bob",
                store.properties.get("rule.admins.users"));
    }
}
