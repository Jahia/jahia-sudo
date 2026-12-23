package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.audit.AuditTrail;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A save of the page never changes the meaning of a key silently. A key that the file holds with a
 * value that the module refuses stays until the administrator gives a value, removes the key on
 * purpose, or removes its rule: an empty target never becomes root, an empty list of proofs never
 * becomes the password.
 */
public class SettingsUnusableValueTest {

    private Map<String, String> properties;
    private int writes;
    private SettingsAdminService service;
    private HttpServletRequest request;
    private AuditTrail audit;

    private final SettingsStore store = new SettingsStore() {
        @Override
        public StoredConfiguration read() {
            return new StoredConfiguration(properties, true);
        }

        @Override
        public void write(Map<String, String> newProperties) {
            writes++;
            properties = new TreeMap<>(newProperties);
            service.modified(new HashMap<>(newProperties));
        }
    };

    @Before
    public void setUp() {
        properties = new TreeMap<>();
        AccessCheck access = mock(AccessCheck.class);
        when(access.isAllowed()).thenReturn(true);
        when(access.currentUserName()).thenReturn("bob");
        request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("192.0.2.10");
        MailGateway mail = mock(MailGateway.class);
        when(mail.isEnabled()).thenReturn(true);
        when(mail.send(any(), any(), anyString(), anyString())).thenReturn(true);
        service = new SettingsAdminService();
        service.setStore(store);
        service.setAccessCheck(access);
        service.setSnapshot(null);
        service.setNotifier(new ChangeNotifier(mail, new ServerIdentity("host", null), (task, delay) -> task.run()));
    }

    @After
    public void tearDown() {
        if (audit != null) {
            audit.close();
        }
        service.deactivate();
    }

    private void file(String... keysAndValues) {
        for (int i = 0; i < keysAndValues.length; i += 2) {
            properties.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        service.activate(new HashMap<>(properties));
        audit = AuditTrail.open();
    }

    /** What the page sends back: the form that it read, with one change of the duration. */
    private SaveOutcome saveWhatThePageShows(Set<String> removeKeys) throws IOException {
        SettingsView view = service.read(request);
        SettingsForm shown = view.getForm();
        SettingsForm.Builder form = SettingsForm.builder()
                .enabled(shown.isEnabled())
                .durationSeconds(600)
                .maxAttempts(shown.getMaxAttempts())
                .attemptWindowSeconds(shown.getAttemptWindowSeconds())
                .factorMinAgeSeconds(shown.getFactorMinAgeSeconds())
                .rules(shown.getRules())
                .rootLoginMode(shown.getRootLoginMode())
                .allowedIps(shown.getAllowedIps())
                .clientIpHeader(shown.getClientIpHeader())
                .clientIpPosition(shown.getClientIpPosition())
                .trustContainerAddress(shown.isTrustContainerAddress())
                .notifyOnConfigChange(shown.isNotifyOnConfigChange());
        return service.save(request, new SaveRequest(form.build(), view.getRevision(), Collections.emptySet(),
                removeKeys));
    }

    private static List<String> errors(SaveOutcome outcome) {
        return outcome.getErrors().stream().map(error -> error.getField() + " " + error.getCode())
                .collect(Collectors.toList());
    }

    @Test
    public void aSaveOfAnotherFieldNeverTurnsAnEmptyTargetIntoRoot() throws IOException {
        file("rule.ops.users", "alice", "rule.ops.target", "");

        SaveOutcome outcome = saveWhatThePageShows(Set.of());

        assertEquals(SaveOutcome.Status.INVALID, outcome.getStatus());
        assertEquals(List.of("rules.0.target INVALID_TARGET"), errors(outcome));
        assertEquals("the key stays as the file holds it", "", properties.get("rule.ops.target"));
        assertEquals(0, writes);
    }

    @Test
    public void aSaveOfAnotherFieldNeverTurnsEmptyProofsIntoThePassword() throws IOException {
        file("rule.ops.users", "alice", "rule.ops.proofs", "");

        SaveOutcome outcome = saveWhatThePageShows(Set.of());

        assertEquals(SaveOutcome.Status.INVALID, outcome.getStatus());
        assertTrue(errors(outcome).toString(), errors(outcome).contains("rules.0.proofs NO_PROOF"));
        assertEquals("", properties.get("rule.ops.proofs"));
    }

    @Test
    public void anEmptyHeaderStaysUntilTheAdministratorRemovesItOnPurpose() throws IOException {
        file("rule.ops.users", "alice", "rootLogin.clientIpHeader", "");

        SaveOutcome refused = saveWhatThePageShows(Set.of());

        assertEquals(List.of("rootLogin.clientIpHeader EMPTY_IN_FILE"), errors(refused));
        assertEquals("", properties.get("rootLogin.clientIpHeader"));

        SaveOutcome saved = saveWhatThePageShows(Set.of("rootLogin.clientIpHeader"));

        assertEquals(SaveOutcome.Status.SAVED, saved.getStatus());
        assertFalse(properties.containsKey("rootLogin.clientIpHeader"));
        assertTrue(audit.lines().toString(), audit.lines().contains("INFO sudo: SETTINGS_CHANGED via=page user=bob"
                + " keys=[elevation.durationSeconds, rootLogin.clientIpHeader] removed=[rootLogin.clientIpHeader]"));
    }

    @Test
    public void theSameGoesForThePositionTheAddressesAndTheListsOfARule() throws IOException {
        file("rule.ops.users", "alice", "rule.ops.groups", "", "rootLogin.clientIpHeader", "X-Real-IP",
                "rootLogin.clientIpPosition", "", "rootLogin.allowedIps", "");

        SaveOutcome refused = saveWhatThePageShows(Set.of());

        assertEquals(List.of("rootLogin.allowedIps EMPTY_IN_FILE", "rootLogin.clientIpPosition EMPTY_IN_FILE",
                "rules.0.groups EMPTY_IN_FILE"), errors(refused));
        assertEquals(0, writes);
    }

    @Test
    public void removingTheRuleRemovesItsEmptyKeys() throws IOException {
        file("rule.ops.users", "alice", "rule.ops.target", "", "rule.admins.users", "carol");
        SettingsView view = service.read(request);
        SettingsForm shown = view.getForm();
        SettingsForm form = SettingsForm.builder()
                .rules(List.of(shown.getRules().get(0)))
                .build();

        SaveOutcome outcome = service.save(request, new SaveRequest(form, view.getRevision(), Collections.emptySet()));

        assertEquals(errors(outcome).toString(), SaveOutcome.Status.SAVED, outcome.getStatus());
        assertNull(properties.get("rule.ops.target"));
        assertNull(properties.get("rule.ops.users"));
    }

    @Test
    public void thePageShowsTheEffectiveTargetAndProofsOfARuleThatDoesNotWriteThem() throws IOException {
        file("rule.ops.users", "alice");

        RuleForm rule = service.read(request).getForm().getRules().get(0);

        assertEquals("root", rule.getTarget());
        assertEquals(List.of("password"), rule.getProofs());
    }

    @Test
    public void aSaveOfTheShownValuesDoesNotAddTheDefaultTargetToTheFile() throws IOException {
        file("rule.ops.users", "alice");

        assertEquals(SaveOutcome.Status.SAVED, saveWhatThePageShows(Set.of()).getStatus());

        assertFalse(properties.containsKey("rule.ops.target"));
        assertFalse(properties.containsKey("rule.ops.proofs"));
    }

    @Test
    public void thePageShowsAnEmptyValueAsEmptyAndNamesItsKey() throws IOException {
        file("rule.ops.users", "alice", "rule.ops.target", "", "elevation.durationSeconds", "",
                "elevation.maxAttempts", "7", "rootLogin", "");

        SettingsView view = service.read(request);

        assertEquals("", view.getForm().getRules().get(0).getTarget());
        assertNull("an unusable number shows no value", view.getForm().getDurationSeconds());
        assertEquals(Integer.valueOf(7), view.getForm().getMaxAttempts());
        assertEquals("an unusable mode shows no choice", "", view.getForm().getRootLoginMode());
        assertEquals(List.of("elevation.durationSeconds", "rootLogin", "rule.ops.target"), view.getEmptyKeys());
    }

    @Test
    public void aSaveNeverRemovesAKeyThatThePageDoesNotShow() throws IOException {
        file("rule.ops.users", "alice", "rule.ops.colour", "blue", "rule.a.b.users", "eve");

        assertEquals(SaveOutcome.Status.SAVED, saveWhatThePageShows(Set.of()).getStatus());

        assertEquals("blue", properties.get("rule.ops.colour"));
        assertEquals("eve", properties.get("rule.a.b.users"));
    }

    @Test
    public void theMailNamesTheMeaningOfARemovedKey() {
        ConfigChange change = ConfigChange.of(Map.of("rule.ops.users", "alice", "rule.ops.target", ""),
                Map.of("rule.ops.users", "alice"), ConfigChange.Origin.PAGE, "bob", 0L);

        String body = ChangeMail.body(change, new ServerIdentity("host", null));

        assertTrue(body, body.contains("- rule.ops.target: (empty: a value that the module refuses) -> (not set: the"
                + " module uses its default, root)\n"));
    }
}
