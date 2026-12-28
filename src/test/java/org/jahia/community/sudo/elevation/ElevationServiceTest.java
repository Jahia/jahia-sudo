package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.PostedEvents;
import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.community.sudo.proof.ProofVerifier;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.usermanager.JahiaGroupManagerService;
import org.jahia.services.usermanager.JahiaUser;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ElevationServiceTest {

    private static final String ALICE_PATH = "/users/ab/alice";
    private static final String ROOT_PATH = "/users/root";
    private static final String ATTR = SudoConstants.SESSION_ATTR_ELEVATION;
    /** The HTTP session of alice started at this instant; the clock of the tests reads 1 000 000. */
    private static final long SESSION_STARTED_AT = 400_000L;

    private long now;
    private ElevationService service;
    private PostedEvents posted;
    private JahiaUserManagerService userManager;
    private JahiaGroupManagerService groupManager;
    private ProofVerifier passwordVerifier;
    private HttpServletRequest request;
    private HttpSession session;
    private Map<String, Object> sessionAttributes;
    private JahiaUser alice;
    private JCRUserNode aliceNode;
    private JahiaUser rootUser;
    private JCRUserNode rootNode;

    @Before
    public void setUp() {
        now = 1_000_000L;
        userManager = mock(JahiaUserManagerService.class);
        groupManager = mock(JahiaGroupManagerService.class);
        passwordVerifier = mock(ProofVerifier.class);
        when(passwordVerifier.getType()).thenReturn("password");

        alice = user("alice", ALICE_PATH, false);
        aliceNode = mock(JCRUserNode.class);
        when(aliceNode.getPath()).thenReturn(ALICE_PATH);
        when(userManager.lookupUserByPath(ALICE_PATH)).thenReturn(aliceNode);

        rootUser = user("root", ROOT_PATH, true);
        rootNode = mock(JCRUserNode.class);
        when(rootNode.getPath()).thenReturn(ROOT_PATH);
        when(rootNode.getJahiaUser()).thenReturn(rootUser);
        when(userManager.getRootUserName()).thenReturn("root");
        when(userManager.lookupRootUser()).thenReturn(rootNode);
        when(userManager.lookupUserByPath(ROOT_PATH)).thenReturn(rootNode);

        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong())).thenReturn(true);

        sessionAttributes = new HashMap<>();
        session = mock(HttpSession.class);
        when(session.getAttribute(anyString())).thenAnswer(i -> sessionAttributes.get(i.<String>getArgument(0)));
        doAnswer(i -> sessionAttributes.put(i.getArgument(0), i.getArgument(1)))
                .when(session).setAttribute(anyString(), any());
        doAnswer(i -> sessionAttributes.remove(i.<String>getArgument(0))).when(session).removeAttribute(anyString());
        when(session.getCreationTime()).thenReturn(SESSION_STARTED_AT);
        request = mock(HttpServletRequest.class);
        when(request.getSession(false)).thenReturn(session);
        when(request.getRemoteAddr()).thenReturn("192.0.2.10");
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(alice);

        service = new ElevationService();
        posted = new PostedEvents();
        service.setSecurityEvents(posted.on(() -> now));
        service.setClock(() -> now);
        service.setUserManager(userManager);
        service.setGroupManager(groupManager);
        service.addVerifier(passwordVerifier);
        service.configure(rules("rule.admins.users", "alice"));
    }

    private static JahiaUser user(String name, String path, boolean root) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn(name);
        when(user.getName()).thenReturn(name);
        when(user.getLocalPath()).thenReturn(path);
        when(user.isRoot()).thenReturn(root);
        return user;
    }

    private static Map<String, Object> rules(String... keyValues) {
        Map<String, Object> properties = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            properties.put(keyValues[i], keyValues[i + 1]);
        }
        return properties;
    }

    // ---------------------------------------------------------------- elevate

    @Test
    public void grantsAnElevationWhenTheProofIsValidAndARuleAllowsIt() {
        ElevationResult result = service.elevate(request, "password", "s3cret", null);

        assertTrue(result.isSuccess());
        assertNull(result.getError());
        assertTrue(result.getStatus().isElevated());
        assertEquals("alice", result.getStatus().getRealUser());
        assertEquals("root", result.getStatus().getTargetUser());
        assertEquals(900L, result.getStatus().getRemainingSeconds());
        assertEquals(now + 900_000L, result.getStatus().getExpiresAt());
    }

    @Test
    public void storesTheElevationInTheHttpSessionAsAPlainString() {
        service.elevate(request, "password", "s3cret", null);

        Object stored = sessionAttributes.get(ATTR);
        assertTrue(stored instanceof String);
        Elevation elevation = Elevation.decode((String) stored).get();
        assertEquals(ALICE_PATH, elevation.getRealUserPath());
        assertEquals(ROOT_PATH, elevation.getTargetUserPath());
        assertEquals("admins", elevation.getRuleId());
    }

    @Test
    public void renewsTheSessionIdWhenPrivilegesChange() {
        service.elevate(request, "password", "s3cret", null);

        verify(request).changeSessionId();
    }

    @Test
    public void usesThePasswordProofWhenNoneIsNamed() {
        assertTrue(service.elevate(request, null, "s3cret", null).isSuccess());
        assertTrue(service.elevate(request, "  ", "s3cret", null).isSuccess());
    }

    @Test
    public void postsTheStartAndTheEndThatTheUserAsksFor() {
        service.elevate(request, "password", "s3cret", null);
        assertEquals("alice", posted.last().get("actor"));
        assertEquals(ROOT_PATH, posted.last().get("targetPath"));
        assertEquals("admins", posted.last().get("rule"));

        service.drop(request);
        service.drop(request);

        assertEquals(List.of("SUDO_ELEVATION_STARTED", "SUDO_ELEVATION_ENDED"), posted.types());
        assertEquals("ended by the user", posted.last().get("reason"));
        assertEquals("root", posted.last().get("target"));
        assertEquals("192.0.2.10", posted.last().get("sourceIp"));
    }

    @Test
    public void postsARefusalWithoutTheProof() {
        service.elevate(request, "password", "wrong-value", null);

        assertEquals(List.of("SUDO_ELEVATION_REFUSED"), posted.types());
        assertEquals("PROOF_FAILED", posted.last().get("reason"));
        assertEquals("failure", posted.last().get("outcome"));
        assertFalse(posted.last().toString(), posted.last().toString().contains("wrong-value"));
    }

    @Test
    public void postsNoPasswordThatTheUserPutInTheFieldOfTheProofType() {
        service.elevate(request, "s3cret", "password", null);

        assertEquals("unknown", posted.last().get("proofType"));
        assertFalse(posted.last().toString(), posted.last().toString().contains("s3cret"));
    }

    @Test
    public void theEndNamesTheUserWhoElevatedWhenTheSessionHoldsAnotherUser() {
        service.elevate(request, "password", "s3cret", null);

        service.resolve(request, user("bob", "/users/cd/bob", false));

        assertEquals("SUDO_ELEVATION_ENDED", posted.types().get(1));
        assertEquals(alice.getLocalPath(), posted.last().get("actorPath"));
        assertEquals("session user changed", posted.last().get("reason"));
    }

    @Test
    public void postsTheEndOfAnElevationThatExpired() {
        service.elevate(request, "password", "s3cret", null);
        now += 24 * 3_600_000L;

        service.resolve(request, alice);
        service.resolve(request, alice);

        assertEquals(List.of("SUDO_ELEVATION_STARTED", "SUDO_ELEVATION_ENDED"), posted.types());
        assertEquals("expired", posted.last().get("reason"));
    }

    @Test
    public void postsOneEventForARevocationOfEveryElevation() {
        service.revokeAll();

        assertEquals(List.of("SUDO_ELEVATIONS_REVOKED"), posted.types());
        assertEquals("success", posted.last().get("outcome"));
        assertEquals("THIS_SERVER", posted.last().get("reach"));
    }

    @Test
    public void refusesARequestThatWasNotAuthenticatedFromTheSession() {
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(null);

        ElevationResult result = service.elevate(request, "password", "s3cret", null);

        assertFalse(result.isSuccess());
        assertEquals(ElevationError.NOT_SESSION_AUTHENTICATED, result.getError());
        assertTrue(sessionAttributes.isEmpty());
    }

    @Test
    public void tellsRootThatItIsAlreadyRoot() {
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(rootUser);

        assertEquals(ElevationError.ALREADY_ROOT, service.elevate(request, "password", "x", null).getError());
    }

    @Test
    public void aCallerWithNoSessionGetsTheSameAnswerWhetherTheModuleIsEnabledOrNot() {
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(null);
        ElevationError whileEnabled = service.elevate(request, "password", "x", null).getError();
        service.configure(rules("enabled", "false", "rule.admins.users", "alice"));

        ElevationError whileDisabled = service.elevate(request, "password", "x", null).getError();

        assertEquals(ElevationError.NOT_SESSION_AUTHENTICATED, whileEnabled);
        assertEquals(whileEnabled, whileDisabled);
    }

    @Test
    public void aCallerWithAUserButNoSessionGetsTheSameAnswerWhetherTheModuleIsEnabledOrNot() {
        when(request.getSession(false)).thenReturn(null);
        ElevationError whileEnabled = service.elevate(request, "password", "x", null).getError();
        service.configure(rules("enabled", "false", "rule.admins.users", "alice"));

        assertEquals(ElevationError.NOT_SESSION_AUTHENTICATED, whileEnabled);
        assertEquals(whileEnabled, service.elevate(request, "password", "x", null).getError());
    }

    @Test
    public void refusesCleanlyAfterAValidProofWhenAPathCannotBeStoredInTheRecord() {
        // The record of an elevation separates its fields with a bar: a path with one cannot be stored.
        String barPath = "/users/ab/al|ice";
        JahiaUser withBar = user("alice", barPath, false);
        when(userManager.lookupUserByPath(barPath)).thenReturn(aliceNode);
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(withBar);
        AuditTrail trail = AuditTrail.open();
        try {
            ElevationResult result = service.elevate(request, "password", "s3cret", null);

            assertFalse(result.isSuccess());
            assertEquals(ElevationError.NOT_ALLOWED, result.getError());
            assertEquals(List.of("WARN sudo: GRANT_NOT_STORABLE user=alice path=/users/ab/al|ice target=root"
                    + " target-path=/users/root the elevation cannot be written in a session record",
                    "WARN sudo: REFUSED reason=NOT_ALLOWED user=alice path=/users/ab/al|ice target=root"
                            + " proof=password ip=192.0.2.10"), trail.lines());
            assertNull(sessionAttributes.get(ATTR));
        } finally {
            trail.close();
        }
    }

    @Test
    public void namesThePathOfTheTargetWhenItIsTheOneThatCannotBeStored() {
        when(rootNode.getPath()).thenReturn("/users/ro|ot");
        AuditTrail trail = AuditTrail.open();
        try {
            assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "password", "s3cret", null).getError());

            assertEquals("WARN sudo: GRANT_NOT_STORABLE user=alice path=" + ALICE_PATH + " target=root"
                    + " target-path=/users/ro|ot the elevation cannot be written in a session record",
                    trail.lines().get(0));
        } finally {
            trail.close();
        }
    }

    // ---------------------------------------------------------------- a grant that does not happen is given back

    /** Makes the elevation that fails in a way that is not a wrong proof: the record cannot hold the path. */
    private void makeTheRecordUnstorable() {
        String barPath = "/users/ab/al|ice";
        JahiaUser withBar = user("alice", barPath, false);
        when(userManager.lookupUserByPath(barPath)).thenReturn(aliceNode);
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(withBar);
    }

    /** One attempt that fails; an Error that the module does not catch gives null. */
    private ElevationError failingAttempt() {
        try {
            return service.elevate(request, "password", "s3cret", null).getError();
        } catch (Error e) {
            return null;
        }
    }

    private void assertTheBudgetOfGrantsIsNeverSpentByFailingAttempts() {
        // The attempts are spread over the budget window, so that the limiter of attempts never blocks first.
        service.configure(rules("rule.admins.users", "alice", "elevation.attemptWindowSeconds", "60"));
        for (int i = 0; i <= Revocation.MAX_GRANTS + 2; i++) {
            assertNotSame("attempt " + i, ElevationError.ELEVATION_LIMIT, failingAttempt());
            now += 61_000L;
        }
    }

    private void assertTheFailingAttemptsStayCountedByTheLimiter() {
        for (int i = 0; i < 3; i++) {
            failingAttempt();
        }
        assertEquals(ElevationError.THROTTLED, failingAttempt());
    }

    @Test
    public void anElevationThatCannotBeStoredGivesItsGrantBack() {
        makeTheRecordUnstorable();

        assertTheBudgetOfGrantsIsNeverSpentByFailingAttempts();
    }

    @Test
    public void anElevationThatCannotBeStoredStaysCountedByTheLimiter() {
        makeTheRecordUnstorable();

        assertTheFailingAttemptsStayCountedByTheLimiter();
    }

    @Test
    public void aVerifierThatCannotLoadAClassGivesItsGrantBack() {
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong()))
                .thenThrow(new NoClassDefFoundError("org/example/Missing"));

        assertTheBudgetOfGrantsIsNeverSpentByFailingAttempts();
    }

    @Test
    public void aVerifierThatCannotLoadAClassStaysCountedByTheLimiter() {
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong()))
                .thenThrow(new NoClassDefFoundError("org/example/Missing"));

        assertTheFailingAttemptsStayCountedByTheLimiter();
    }

    @Test
    public void aVerifierThatThrowsAnErrorGivesItsGrantBack() {
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong())).thenThrow(new OutOfMemoryError("test"));

        assertTheBudgetOfGrantsIsNeverSpentByFailingAttempts();
        doReturn(true).when(passwordVerifier).verify(eq(aliceNode), eq("s3cret"), anyLong());
        assertTrue("the user can still elevate", service.elevate(request, "password", "s3cret", null).isSuccess());
    }

    @Test
    public void aVerifierThatThrowsAnErrorStaysCountedByTheLimiter() {
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong())).thenThrow(new OutOfMemoryError("test"));

        assertTheFailingAttemptsStayCountedByTheLimiter();
    }

    @Test
    public void refusesEverythingWhenTheModuleIsDisabled() {
        service.configure(rules("enabled", "false", "rule.admins.users", "alice"));

        assertEquals(ElevationError.DISABLED, service.elevate(request, "password", "s3cret", null).getError());
        verify(passwordVerifier, never()).verify(any(), anyString(), anyLong());
    }

    @Test
    public void refusesAWrongProofAndLeavesTheSessionUntouched() {
        ElevationResult result = service.elevate(request, "password", "wrong", null);

        assertEquals(ElevationError.PROOF_FAILED, result.getError());
        assertFalse(result.getStatus().isElevated());
        assertTrue(sessionAttributes.isEmpty());
        verify(request, never()).changeSessionId();
    }

    @Test
    public void stopsCheckingProofsAfterTooManyFailures() {
        for (int i = 0; i < 3; i++) {
            assertEquals(ElevationError.PROOF_FAILED, service.elevate(request, "password", "wrong", null).getError());
        }

        ElevationResult result = service.elevate(request, "password", "s3cret", null);

        assertEquals(ElevationError.THROTTLED, result.getError());
        verify(passwordVerifier, times(3)).verify(any(), anyString(), anyLong());
        assertTrue(sessionAttributes.isEmpty());
    }

    @Test
    public void wrongProofsSentAtTheSameTimeCannotPassTheLimit() throws Exception {
        int threads = 32;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.execute(() -> {
                    try {
                        start.await();
                        service.elevate(request, "password", "wrong", null);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        // 3 attempts are allowed: no more than 3 proofs reach the verifier, however many arrive.
        verify(passwordVerifier, times(3)).verify(any(), anyString(), anyLong());
    }

    @Test
    public void aNewConfigurationDuringTheProofCheckWins() {
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong())).thenAnswer(invocation -> {
            service.configure(rules("rule.admins.users", "alice", "rule.admins.target", "deployer"));
            return true;
        });

        service.elevate(request, "password", "s3cret", null);

        assertFalse("the rule no longer leads to root", service.resolve(request, alice).isPresent());
    }

    @Test
    public void revokingKeepsTheSettings() {
        service.configure(rules("rule.admins.users", "alice", "elevation.durationSeconds", "120"));

        service.revokeAll();

        assertEquals(120, service.getSettings().getDurationSeconds());
        assertEquals(1, service.getSettings().getRules().size());
    }

    @Test
    public void throttlingNeverLocksTheAccount() throws Exception {
        for (int i = 0; i < 5; i++) {
            service.elevate(request, "password", "wrong", null);
        }

        verify(aliceNode, never()).setProperty(anyString(), anyBoolean());
        verify(aliceNode, never()).setProperty(anyString(), anyString());
        verify(session, never()).invalidate();
    }

    @Test
    public void allowsNewAttemptsWhenTheThrottleWindowHasPassed() {
        for (int i = 0; i < 3; i++) {
            service.elevate(request, "password", "wrong", null);
        }

        now += 600_000L;

        assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());
    }

    @Test
    public void aSuccessClearsEarlierFailures() {
        service.elevate(request, "password", "wrong", null);
        service.elevate(request, "password", "wrong", null);
        assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());

        service.elevate(request, "password", "wrong", null);
        service.elevate(request, "password", "wrong", null);

        assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());
    }

    // ---------------------------------------------------------------- the budget of grants of a user

    /** The window of the budget with the duration of the tests, 900 s, and two margins of the clock. */
    private static final long BUDGET_WINDOW_MILLIS = 900_000L + 2 * ElevationService.CLOCK_TOLERANCE_MILLIS;

    @Test
    public void aLoopOfElevationsAndEndsMeetsTheBudgetOfTheUser() {
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            assertTrue("grant " + i, service.elevate(request, "password", "s3cret", null).isSuccess());
            assertTrue(service.drop(request).isSuccess());
        }

        ElevationResult refused;
        AuditTrail trail = AuditTrail.open();
        try {
            refused = service.elevate(request, "password", "s3cret", null);
            assertEquals(List.of("WARN sudo: REFUSED reason=ELEVATION_LIMIT user=alice path=/users/ab/alice target=root"
                    + " proof=password ip=192.0.2.10"), trail.lines());
        } finally {
            trail.close();
        }

        assertEquals(ElevationError.ELEVATION_LIMIT, refused.getError());
        assertTrue(sessionAttributes.isEmpty());
        verify(passwordVerifier, times(Revocation.MAX_GRANTS)).verify(any(), anyString(), anyLong());
    }

    @Test
    public void aFewElevationsInAFewMinutesAreNeverRefused() {
        for (int i = 0; i < 6; i++) {
            assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());
            assertTrue(service.drop(request).isSuccess());
            now += 60_000L;
        }
    }

    @Test
    public void theBudgetComesBackWhenItsWindowHasPassed() {
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            service.elevate(request, "password", "s3cret", null);
            service.drop(request);
        }
        now += BUDGET_WINDOW_MILLIS;

        assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());
    }

    @Test
    public void aProofThatFailsTakesNoGrantOfTheBudget() {
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            assertEquals(ElevationError.PROOF_FAILED, service.elevate(request, "password", "wrong", null).getError());
            now += 600_000L;
        }
        now -= 600_000L * Revocation.MAX_GRANTS;

        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());
            service.drop(request);
        }
    }

    @Test
    public void theBudgetOfOneUserLeavesTheElevationOfAnotherUserValid() {
        JahiaUser bob = user("bob", "/users/cd/bob", false);
        JCRUserNode bobNode = mock(JCRUserNode.class);
        when(bobNode.getPath()).thenReturn("/users/cd/bob");
        when(userManager.lookupUserByPath("/users/cd/bob")).thenReturn(bobNode);
        when(passwordVerifier.verify(eq(bobNode), eq("b0b"), anyLong())).thenReturn(true);
        service.configure(rules("rule.admins.users", "alice, bob"));
        Map<String, Object> bobAttributes = new HashMap<>();
        HttpServletRequest bobRequest = requestOf(bob, bobAttributes);
        assertTrue(service.elevate(bobRequest, "password", "b0b", null).isSuccess());

        for (int i = 0; i <= Revocation.MAX_GRANTS; i++) {
            service.elevate(request, "password", "s3cret", null);
            service.drop(request);
        }

        assertTrue("one user cannot end the elevation of another", service.resolve(bobRequest, bob).isPresent());
        assertEquals(ElevationError.ELEVATION_LIMIT, service.elevate(request, "password", "s3cret", null).getError());
    }

    private static HttpServletRequest requestOf(JahiaUser user, Map<String, Object> attributes) {
        HttpSession other = mock(HttpSession.class);
        when(other.getAttribute(anyString())).thenAnswer(i -> attributes.get(i.<String>getArgument(0)));
        doAnswer(i -> attributes.put(i.getArgument(0), i.getArgument(1))).when(other).setAttribute(anyString(), any());
        doAnswer(i -> attributes.remove(i.<String>getArgument(0))).when(other).removeAttribute(anyString());
        when(other.getCreationTime()).thenReturn(SESSION_STARTED_AT);
        HttpServletRequest otherRequest = mock(HttpServletRequest.class);
        when(otherRequest.getSession(false)).thenReturn(other);
        when(otherRequest.getRemoteAddr()).thenReturn("192.0.2.20");
        when(otherRequest.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(user);
        return otherRequest;
    }

    @Test
    public void refusesAUserThatNoRuleAllowsEvenWithAValidProof() {
        service.configure(rules("rule.admins.users", "carol"));

        ElevationResult result = service.elevate(request, "password", "s3cret", null);

        assertEquals(ElevationError.NOT_ALLOWED, result.getError());
        assertTrue(sessionAttributes.isEmpty());
    }

    @Test
    public void neverChecksTheProofOfAUserThatNoRuleAllows() {
        // Such a user must not be able to use the API to test passwords, nor to add failed
        // binds to a directory account.
        service.configure(rules("rule.admins.users", "carol"));

        for (int i = 0; i < 5; i++) {
            assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "password", "wrong", null).getError());
        }

        verify(passwordVerifier, never()).verify(any(), anyString(), anyLong());
    }

    @Test
    public void refusesAProofThatTheRuleDoesNotAccept() {
        ProofVerifier totp = mock(ProofVerifier.class);
        when(totp.getType()).thenReturn("totp");
        when(totp.verify(any(), anyString(), anyLong())).thenReturn(true);
        service.addVerifier(totp);

        assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "totp", "123456", null).getError());
        verify(totp, never()).verify(any(), anyString(), anyLong());
    }

    @Test
    public void acceptsAnyProofThatTheRuleLists() {
        ProofVerifier totp = mock(ProofVerifier.class);
        when(totp.getType()).thenReturn("totp");
        when(totp.verify(eq(aliceNode), eq("123456"), anyLong())).thenReturn(true);
        service.addVerifier(totp);
        service.configure(rules("rule.admins.users", "alice", "rule.admins.proofs", "password,totp"));

        assertTrue(service.elevate(request, "TOTP", "123456", null).isSuccess());
        assertTrue(service.getProofTypes().contains("totp"));
    }

    @Test
    public void refusesAnOversizedProofWithoutCheckingIt() {
        String huge = "x".repeat(5000);

        assertEquals(ElevationError.PROOF_FAILED, service.elevate(request, "password", huge, null).getError());
        assertEquals(ElevationError.PROOF_FAILED, service.elevate(request, "password", "", null).getError());
        verify(passwordVerifier, never()).verify(any(), anyString(), anyLong());
    }

    @Test
    public void refusesATargetNameOfMoreThan255CharactersBeforeAnyLookup() {
        String tooLong = "t".repeat(256);

        assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "password", "s3cret", tooLong).getError());

        verify(userManager, never()).lookupUser(tooLong);
        verify(passwordVerifier, never()).verify(any(), anyString(), anyLong());
    }

    @Test
    public void goesOnWithATargetNameOf255Characters() {
        String longest = "t".repeat(255);
        service.configure(rules("rule.long.users", "alice", "rule.long.target", longest));
        JahiaUser target = user(longest, "/users/ab/" + longest, false);
        JCRUserNode targetNode = mock(JCRUserNode.class);
        when(targetNode.getPath()).thenReturn("/users/ab/" + longest);
        when(targetNode.getJahiaUser()).thenReturn(target);
        when(userManager.lookupUser(longest)).thenReturn(targetNode);

        assertTrue(service.elevate(request, "password", "s3cret", longest).isSuccess());
    }

    @Test
    public void refusesAProofTypeOfMoreThan32CharactersAndNeverAsksItsVerifier() {
        String tooLong = "p".repeat(33);
        ProofVerifier longVerifier = mock(ProofVerifier.class);
        when(longVerifier.getType()).thenReturn(tooLong);
        when(longVerifier.verify(any(), anyString(), anyLong())).thenReturn(true);
        service.addVerifier(longVerifier);

        assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, tooLong, "s3cret", null).getError());

        verify(longVerifier, never()).verify(any(), anyString(), anyLong());
    }

    @Test
    public void goesOnWithAProofTypeOf32Characters() {
        String longest = "p".repeat(32);
        ProofVerifier longVerifier = mock(ProofVerifier.class);
        when(longVerifier.getType()).thenReturn(longest);
        when(longVerifier.verify(any(), anyString(), anyLong())).thenReturn(true);
        service.addVerifier(longVerifier);
        service.configure(rules("rule.admins.users", "alice", "rule.admins.proofs", longest));

        assertTrue(service.elevate(request, longest, "s3cret", null).isSuccess());
    }

    @Test
    public void aVerifierThatFailsCountsAsAWrongProof() {
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong())).thenThrow(new IllegalStateException("boom"));

        assertEquals(ElevationError.PROOF_FAILED, service.elevate(request, "password", "s3cret", null).getError());
    }

    @Test
    public void aVerifierThatCannotLoadAClassCountsAsAWrongProofWithAnAuditLine() {
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong()))
                .thenThrow(new NoClassDefFoundError("org/example/Missing"));
        AuditTrail trail = AuditTrail.open();
        try {
            assertEquals(ElevationError.PROOF_FAILED, service.elevate(request, "password", "s3cret", null).getError());

            assertEquals(List.of("WARN sudo: REFUSED reason=PROOF_FAILED user=alice path=" + ALICE_PATH
                    + " target=root proof=password ip=192.0.2.10"), trail.lines());
        } finally {
            trail.close();
        }
    }

    @Test
    public void anErrorThatIsNotALinkageErrorIsNotCaughtByTheProofCheck() {
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong())).thenThrow(new OutOfMemoryError("test"));

        assertThrows(OutOfMemoryError.class, () -> service.elevate(request, "password", "s3cret", null));
    }

    @Test
    public void refusesToElevateAUserToItself() {
        service.configure(rules("rule.self.users", "alice", "rule.self.target", "alice"));
        when(aliceNode.getJahiaUser()).thenReturn(alice);
        when(userManager.lookupUser("alice")).thenReturn(aliceNode);

        assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "password", "s3cret", "alice").getError());
    }

    @Test
    public void refusesWhenTheSessionEndsWhileTheElevationIsGranted() {
        when(request.changeSessionId()).thenThrow(new IllegalStateException("no session"));

        ElevationResult result = service.elevate(request, "password", "s3cret", null);

        assertEquals(ElevationError.NOT_SESSION_AUTHENTICATED, result.getError());
        assertTrue(sessionAttributes.isEmpty());
    }

    @Test
    public void namesTheAccountThatWasFoundWhenTheSessionEndsWhileTheElevationIsGranted() {
        // The caller names no target, so the target is root. The account of root has another name.
        when(rootUser.getUsername()).thenReturn("superadmin");
        when(request.changeSessionId()).thenThrow(new IllegalStateException("no session"));
        AuditTrail trail = AuditTrail.open();
        try {
            service.elevate(request, "password", "s3cret", null);

            assertEquals(List.of("WARN sudo: REFUSED reason=NOT_SESSION_AUTHENTICATED user=alice path=" + ALICE_PATH
                    + " target=superadmin proof=password ip=192.0.2.10"), trail.lines());
        } finally {
            trail.close();
        }
    }

    @Test
    public void aTargetThatBringsFalseFieldsComesOutAsOneQuotedValue() {
        AuditTrail trail = AuditTrail.open();
        try {
            service.elevate(request, "password", "s3cret", "root proof=totp ip=203.0.113.9");

            assertEquals(List.of("WARN sudo: REFUSED reason=NOT_ALLOWED user=alice path=" + ALICE_PATH
                    + " target=\"root proof=totp ip=203.0.113.9\" proof=password ip=192.0.2.10"), trail.lines());
        } finally {
            trail.close();
        }
    }

    private static final List<String> REFUSED_KEYS = List.of("reason", "user", "path", "target", "proof", "ip");

    @Test
    public void aRefusalHoldsExactlyOneFieldOfEachKeyWhateverTheTargetHolds() {
        AuditTrail trail = AuditTrail.open();
        try {
            service.elevate(request, "password", "s3cret", "root proof=totp ip=203.0.113.9 key=value");

            assertEquals(1, trail.lines().size());
            assertEquals(REFUSED_KEYS, AuditTrail.fieldKeys(trail.lines().get(0)));
        } finally {
            trail.close();
        }
    }

    @Test
    public void aRefusalHoldsExactlyOneFieldOfEachKeyWhateverTheProofTypeHolds() {
        AuditTrail trail = AuditTrail.open();
        try {
            service.elevate(request, "password target=root key=value", "s3cret", null);

            assertEquals(1, trail.lines().size());
            assertTrue(trail.lines().get(0), trail.lines().get(0).contains(" proof=\"password target=root key=value\" "));
            assertEquals(REFUSED_KEYS, AuditTrail.fieldKeys(trail.lines().get(0)));
        } finally {
            trail.close();
        }
    }

    // ---------------------------------------------------------- the refusals of a request with no signed-in user

    private void refusalsWithNoUser(int count) {
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(null);
        for (int i = 0; i < count; i++) {
            service.elevate(request, "password", "x", null);
        }
    }

    @Test
    public void writesAtMostTenRefusalsAMinuteForRequestsWithNoUser() {
        AuditTrail trail = AuditTrail.open();
        try {
            refusalsWithNoUser(25);

            assertEquals(10, trail.lines().size());
            assertTrue(trail.lines().get(0), trail.lines().get(0).startsWith(
                    "WARN sudo: REFUSED reason=NOT_SESSION_AUTHENTICATED user=- path=- target=root proof=password ip="));
            assertFalse(trail.lines().get(9), trail.lines().get(9).contains("silenced="));
        } finally {
            trail.close();
        }
    }

    @Test
    public void saysHowManyRefusalsWithNoUserItLeftOutInTheNextMinute() {
        AuditTrail trail = AuditTrail.open();
        try {
            refusalsWithNoUser(25);
            now += 60_000L;
            service.elevate(request, "password", "x", null);

            assertEquals(11, trail.lines().size());
            assertTrue(trail.lines().get(10), trail.lines().get(10).endsWith(" ip=192.0.2.10 silenced=15"));
        } finally {
            trail.close();
        }
    }

    @Test
    public void stillRefusesARequestWithNoUserWhenItsLineIsLeftOut() {
        refusalsWithNoUser(12);

        ElevationResult result = service.elevate(request, "password", "x", null);

        assertEquals(ElevationError.NOT_SESSION_AUTHENTICATED, result.getError());
    }

    @Test
    public void writesEveryRefusalOfASignedInUser() {
        AuditTrail trail = AuditTrail.open();
        try {
            for (int i = 0; i < 25; i++) {
                service.elevate(request, "password", "s3cret", "nobody");
            }

            assertEquals(25, trail.lines().size());
            assertTrue(trail.lines().get(24), trail.lines().get(24).startsWith("WARN sudo: REFUSED reason=NOT_ALLOWED user=alice"));
        } finally {
            trail.close();
        }
    }

    @Test
    public void aSignedInRefusalIsWrittenWhileTheBudgetOfTheAnonymousOneIsSpent() {
        refusalsWithNoUser(25);
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(alice);
        AuditTrail trail = AuditTrail.open();
        try {
            service.elevate(request, "password", "s3cret", "nobody");

            assertEquals(1, trail.lines().size());
        } finally {
            trail.close();
        }
    }

    @Test
    public void cleansTheNameOfTheTargetInTheEntryOfARefusal() {
        AuditTrail trail = AuditTrail.open();
        try {
            service.elevate(request, "password", "s3cret", "nobody\r\nsudo: GRANTED");

            assertEquals(List.of("WARN sudo: REFUSED reason=NOT_ALLOWED user=alice path=" + ALICE_PATH
                    + " target=\"nobody__sudo: GRANTED\" proof=password ip=192.0.2.10"), trail.lines());
        } finally {
            trail.close();
        }
    }

    @Test
    public void writesAnEntryForAnElevationThatIsGranted() {
        AuditTrail trail = AuditTrail.open();
        try {
            service.elevate(request, "password", "s3cret", null);

            assertEquals(List.of("INFO sudo: GRANTED user=alice path=" + ALICE_PATH
                    + " target=root rule=admins proof=password seconds=900 ip=192.0.2.10"), trail.lines());
        } finally {
            trail.close();
        }
    }

    @Test
    public void aRevocationDuringTheProofCheckWins() {
        when(passwordVerifier.verify(eq(aliceNode), eq("s3cret"), anyLong())).thenAnswer(invocation -> {
            service.revokeAll();
            return true;
        });

        assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());

        assertFalse("the grant belongs to the generation that was revoked", service.resolve(request, alice).isPresent());
    }

    @Test
    public void allowsAMemberOfAGroupNamedByARule() {
        service.configure(rules("rule.ops.groups", "sudoers"));
        when(groupManager.isMember("alice", null, "sudoers", null)).thenReturn(true);

        assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());
    }

    @Test
    public void refusesAProofTypeThatARuleAcceptsButNoVerifierProvides() {
        service.configure(rules("rule.admins.users", "alice", "rule.admins.proofs", "password,totp"));

        assertEquals(ElevationError.PROOF_UNAVAILABLE, service.elevate(request, "totp", "123456", null).getError());
    }

    @Test
    public void aUserThatNoRuleNamesDoesNotLearnWhichProofsExist() {
        // The answer must be the same whether the MFA modules are installed or not.
        service.configure(rules("rule.admins.users", "carol", "rule.admins.proofs", "password,totp"));
        assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "totp", "123456", null).getError());

        ProofVerifier totp = mock(ProofVerifier.class);
        when(totp.getType()).thenReturn("totp");
        service.addVerifier(totp);
        assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "totp", "123456", null).getError());
    }

    // ------------------------------------------------- how old the means of a proof must be

    @Test
    public void asksForAMeansOfProofThatIsOlderThanTheSessionWhenNoMinimumAgeIsSet() {
        // Whoever holds the session can enroll an authenticator of their own inside it.
        service.configure(rules("rule.admins.users", "alice", "proof.factorMinAgeSeconds", "0"));

        assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());

        verify(passwordVerifier).verify(aliceNode, "s3cret", SESSION_STARTED_AT);
    }

    @Test
    public void asksForTheMinimumAgeWhenItReachesFurtherBackThanTheSession() {
        // A new sign-in must not be enough to make a fresh authenticator count.
        service.configure(rules("rule.admins.users", "alice", "proof.factorMinAgeSeconds", "900"));

        service.elevate(request, "password", "s3cret", null);

        verify(passwordVerifier).verify(aliceNode, "s3cret", now - 900_000L);
    }

    @Test
    public void asksForTheStartOfTheSessionWhenItReachesFurtherBackThanTheMinimumAge() {
        service.configure(rules("rule.admins.users", "alice", "proof.factorMinAgeSeconds", "60"));

        service.elevate(request, "password", "s3cret", null);

        verify(passwordVerifier).verify(aliceNode, "s3cret", SESSION_STARTED_AT);
    }

    @Test
    public void theLongestMinimumAgeIsComputedWithoutOverflow() {
        // 30 days in milliseconds do not fit in an int.
        service.configure(rules("rule.admins.users", "alice", "proof.factorMinAgeSeconds", "2592000"));

        service.elevate(request, "password", "s3cret", null);

        verify(passwordVerifier).verify(aliceNode, "s3cret", now - 2_592_000_000L);
    }

    @Test
    public void asksForADayByDefault() {
        service.elevate(request, "password", "s3cret", null);

        verify(passwordVerifier).verify(aliceNode, "s3cret", now - 86_400_000L);
    }

    @Test
    public void refusesWithoutCheckingTheProofWhenTheStartOfTheSessionCannotBeRead() {
        when(session.getCreationTime()).thenThrow(new IllegalStateException("session ended"));

        assertEquals(ElevationError.NOT_SESSION_AUTHENTICATED,
                service.elevate(request, "password", "s3cret", null).getError());

        verify(passwordVerifier, never()).verify(any(), anyString(), anyLong());
    }

    @Test
    public void aProofVerifierCanBeRemovedAtRuntime() {
        service.removeVerifier(passwordVerifier);

        assertEquals(ElevationError.PROOF_UNAVAILABLE, service.elevate(request, "password", "s3cret", null).getError());
    }

    @Test
    public void refusesWhenTheTargetAccountDoesNotExistOrIsLocked() {
        service.configure(rules("rule.deploy.users", "alice", "rule.deploy.target", "deployer"));
        assertEquals(ElevationError.TARGET_UNAVAILABLE,
                service.elevate(request, "password", "s3cret", "deployer").getError());

        JCRUserNode deployer = mock(JCRUserNode.class);
        when(deployer.getPath()).thenReturn("/users/deployer");
        when(deployer.isAccountLocked()).thenReturn(true);
        when(userManager.lookupUser("deployer")).thenReturn(deployer);
        assertEquals(ElevationError.TARGET_UNAVAILABLE,
                service.elevate(request, "password", "s3cret", "deployer").getError());
    }

    @Test
    public void elevatesToANamedAccountWhenARuleTargetsIt() {
        service.configure(rules("rule.deploy.users", "alice", "rule.deploy.target", "deployer"));
        JahiaUser deployerUser = user("deployer", "/users/deployer", false);
        JCRUserNode deployer = mock(JCRUserNode.class);
        when(deployer.getPath()).thenReturn("/users/deployer");
        when(deployer.getJahiaUser()).thenReturn(deployerUser);
        when(userManager.lookupUser("deployer")).thenReturn(deployer);
        when(userManager.lookupUserByPath("/users/deployer")).thenReturn(deployer);

        ElevationResult result = service.elevate(request, "password", "s3cret", "deployer");

        assertTrue(result.isSuccess());
        assertEquals("deployer", result.getStatus().getTargetUser());
        assertSame(deployerUser, service.resolve(request, alice).get().getTargetUser());
    }

    @Test
    public void refusesWhenTheRealAccountIsLockedOrGone() {
        when(aliceNode.isAccountLocked()).thenReturn(true);
        assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "password", "s3cret", null).getError());

        when(userManager.lookupUserByPath(ALICE_PATH)).thenReturn(null);
        assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "password", "s3cret", null).getError());
    }

    @Test
    public void refusesWhenThereIsNoHttpSession() {
        when(request.getSession(false)).thenReturn(null);

        assertEquals(ElevationError.NOT_SESSION_AUTHENTICATED,
                service.elevate(request, "password", "s3cret", null).getError());
    }

    // ---------------------------------------------------------------- resolve

    @Test
    public void resolvesTheTargetUserWhileTheElevationIsValid() {
        service.elevate(request, "password", "s3cret", null);
        now += 899_999L;

        Optional<ActiveElevation> active = service.resolve(request, alice);

        assertTrue(active.isPresent());
        assertSame(rootUser, active.get().getTargetUser());
        assertEquals(ALICE_PATH, active.get().getElevation().getRealUserPath());
    }

    @Test
    public void resolvesNothingWhenTheSessionHoldsNoElevation() {
        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void endsTheElevationWhenItsTimeIsUp() {
        service.elevate(request, "password", "s3cret", null);
        now += 900_000L;

        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse("the expired record is removed from the session", sessionAttributes.containsKey(ATTR));
    }

    @Test
    public void endsAnElevationGrantedTooFarInTheFutureOfTheClockOfThisNode() {
        service.elevate(request, "password", "s3cret", null);
        // Another node granted it: its clock is two minutes ahead of the clock of this node.
        now -= 120_000L;

        AuditTrail trail = AuditTrail.open();
        try {
            assertFalse("a clock ahead would extend the elevation by its difference",
                    service.resolve(request, alice).isPresent());
            assertEquals(List.of("INFO sudo: ENDED reason=\"granted 120 s in the future of the clock of this node,"
                    + " more than the tolerance of 60 s\" user=alice target=/users/root"), trail.lines());
        } finally {
            trail.close();
        }
        assertFalse(sessionAttributes.containsKey(ATTR));
    }

    @Test
    public void keepsAnElevationGrantedWithinTheToleranceOfTheClocks() {
        service.elevate(request, "password", "s3cret", null);
        now -= 60_000L;

        assertTrue(service.resolve(request, alice).isPresent());
    }

    @Test
    public void endsEveryElevationWhenAnOperatorRevokesThem() {
        service.elevate(request, "password", "s3cret", null);
        now += 1_000L;

        service.revokeAll();

        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse(sessionAttributes.containsKey(ATTR));
    }

    @Test
    public void endsEveryElevationWhenTheConfigurationChanges() {
        service.elevate(request, "password", "s3cret", null);
        now += 1_000L;

        service.configure(rules("rule.admins.users", "alice"));

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void anElevationGrantedAfterARevocationIsValid() {
        service.revokeAll();
        now += 1L;
        service.elevate(request, "password", "s3cret", null);

        assertTrue(service.resolve(request, alice).isPresent());
    }

    @Test
    public void ignoresAnElevationThatBelongsToAnotherUser() {
        service.elevate(request, "password", "s3cret", null);
        JahiaUser bob = user("bob", "/users/bob", false);

        assertFalse(service.resolve(request, bob).isPresent());
        assertFalse(sessionAttributes.containsKey(ATTR));
        verify(session, never()).invalidate();
    }

    @Test
    public void invalidatesTheSessionWhenTheSessionUserHasBecomeTheTarget() {
        // Would mean that the elevated identity was written into the session: never keep such a session.
        service.elevate(request, "password", "s3cret", null);

        assertFalse(service.resolve(request, rootUser).isPresent());
        verify(session).invalidate();
    }

    @Test
    public void stepsAsideForARootSession() {
        sessionAttributes.put(ATTR, new Elevation(ROOT_PATH, ROOT_PATH, now, now + 1000L, "r", "password",
                new Elevation.Stamp("g", 0L)).encode());

        assertFalse(service.resolve(request, rootUser).isPresent());
        verify(session, never()).invalidate();
    }

    @Test
    public void endsTheElevationWhenTheUserLeavesTheGroupOfItsRule() {
        service.configure(rules("rule.ops.groups", "sudoers"));
        when(groupManager.isMember("alice", null, "sudoers", null)).thenReturn(true);
        service.elevate(request, "password", "s3cret", null);
        assertTrue(service.resolve(request, alice).isPresent());

        when(groupManager.isMember("alice", null, "sudoers", null)).thenReturn(false);

        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse(sessionAttributes.containsKey(ATTR));
        verify(session, never()).invalidate();
    }

    @Test
    public void checksTheSiteGroupOfASiteUser() {
        JahiaUser siteUser = user("dave", "/sites/acme/users/dave", false);
        JCRUserNode siteNode = mock(JCRUserNode.class);
        when(siteNode.getPath()).thenReturn("/sites/acme/users/dave");
        when(userManager.lookupUserByPath("/sites/acme/users/dave")).thenReturn(siteNode);
        when(passwordVerifier.verify(eq(siteNode), eq("pw"), anyLong())).thenReturn(true);
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(siteUser);
        when(groupManager.isMember("dave", "acme", "site-admins", "acme")).thenReturn(true);
        service.configure(rules("rule.site.groups", "site-admins:acme"));

        assertTrue(service.elevate(request, "password", "pw", null).isSuccess());
    }

    @Test
    public void endsTheElevationWhenTheRealAccountIsLockedAfterTheGrant() {
        // An administrator locks an account that was taken over: its elevation must end at once.
        service.elevate(request, "password", "s3cret", null);
        when(aliceNode.isAccountLocked()).thenReturn(true);

        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse(sessionAttributes.containsKey(ATTR));
    }

    @Test
    public void endsTheElevationWhenTheRealAccountIsDeletedAfterTheGrant() {
        service.elevate(request, "password", "s3cret", null);
        when(userManager.lookupUserByPath(ALICE_PATH)).thenReturn(null);

        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse(sessionAttributes.containsKey(ATTR));
    }

    @Test
    public void endsTheElevationWhenTheTargetAccountIsLocked() {
        service.elevate(request, "password", "s3cret", null);
        when(rootNode.isAccountLocked()).thenReturn(true);

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void refusesEveryoneBeforeItsServicesAreBound() {
        ElevationService unbound = new ElevationService();
        unbound.configure(rules("rule.admins.users", "alice"));

        assertEquals(ElevationError.NOT_ALLOWED, unbound.elevate(request, "password", "s3cret", null).getError());
    }

    @Test
    public void allowsNothingBeforeItReadsItsConfiguration() {
        assertEquals(ElevationError.DISABLED,
                new ElevationService().elevate(request, "password", "s3cret", null).getError());
    }

    @Test
    public void dropSurvivesASessionThatEndedMeanwhile() {
        when(request.getSession(false)).thenThrow(new IllegalStateException("invalidated"));

        assertTrue(service.drop(request).isSuccess());
    }

    @Test
    public void resolvesNothingWhenTheModuleIsDisabled() {
        service.elevate(request, "password", "s3cret", null);
        service.configure(rules("enabled", "false"));

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void endsTheElevationWhenTheTargetAccountIsGone() {
        service.elevate(request, "password", "s3cret", null);
        when(userManager.lookupUserByPath(ROOT_PATH)).thenReturn(null);

        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse(sessionAttributes.containsKey(ATTR));
    }

    @Test
    public void removesASessionValueThatIsNotAValidElevation() {
        sessionAttributes.put(ATTR, "not-an-elevation");
        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse(sessionAttributes.containsKey(ATTR));

        sessionAttributes.put(ATTR, 42);
        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse(sessionAttributes.containsKey(ATTR));
    }

    @Test
    public void resolvesNothingWithoutASessionOrAUser() {
        assertFalse(service.resolve(request, null).isPresent());
        when(request.getSession(false)).thenReturn(null);
        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void resolvesNothingWhenTheSessionWasInvalidatedMeanwhile() {
        when(session.getAttribute(ATTR)).thenThrow(new IllegalStateException("invalidated"));

        assertFalse(service.resolve(request, alice).isPresent());
    }

    // ---------------------------------------------------------- status / drop

    @Test
    public void reportsTheStatusOfTheCurrentSession() {
        assertFalse(service.status(request).isElevated());
        assertEquals("alice", service.status(request).getRealUser());

        service.elevate(request, "password", "s3cret", null);
        now += 60_000L;

        ElevationStatus status = service.status(request);
        assertTrue(status.isElevated());
        assertEquals("root", status.getTargetUser());
        assertEquals(840L, status.getRemainingSeconds());
    }

    @Test
    public void reportsNoElevationForAnAnonymousRequest() {
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(null);

        ElevationStatus status = service.status(request);

        assertFalse(status.isElevated());
        assertNull(status.getRealUser());
    }

    @Test
    public void dropEndsTheElevationAtOnce() {
        service.elevate(request, "password", "s3cret", null);

        ElevationResult result = service.drop(request);

        assertTrue(result.isSuccess());
        assertFalse(result.getStatus().isElevated());
        assertFalse(sessionAttributes.containsKey(ATTR));
        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void dropWithoutAnElevationIsHarmless() {
        assertTrue(service.drop(request).isSuccess());
    }

    // ---------------------------------------------------------- an ended elevation that a write brings back

    private static final String BROUGHT_BACK = "INFO sudo: ENDED_ELEVATION_REFUSED user=alice target=" + ROOT_PATH
            + " the elevation was ended before; a request carried a copy of the session from before the end";

    /** A request that read the session before the end writes the session back after it. */
    private void writeBack(Object stored) {
        sessionAttributes.put(ATTR, stored);
    }

    @Test
    public void aDroppedElevationThatALaterWriteOfTheSessionBringsBackStaysEnded() {
        service.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);
        service.drop(request);
        AuditTrail trail = AuditTrail.open();
        try {
            writeBack(granted);
            assertFalse(service.resolve(request, alice).isPresent());
            assertFalse("the record is removed again", sessionAttributes.containsKey(ATTR));
            writeBack(granted);
            assertFalse(service.status(request).isElevated());

            assertEquals("audited once, not on each request", List.of(BROUGHT_BACK), trail.lines());
        } finally {
            trail.close();
        }
    }

    @Test
    public void anElevationOfASessionThatWasInvalidatedStaysEndedIfAWriteBringsItBack() {
        service.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);
        assertFalse(service.resolve(request, rootUser).isPresent());
        verify(session).invalidate();

        writeBack(granted);

        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse("the record is removed again", sessionAttributes.containsKey(ATTR));
    }

    @Test
    public void aRequestThatRefusesAnEndedRecordKeepsANewElevationGrantedMeanwhile() {
        service.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);
        service.drop(request);
        service.elevate(request, "password", "s3cret", null);
        Object fresh = sessionAttributes.get(ATTR);
        // This request reads the record that a write brought back; the new grant lands before its removal.
        when(session.getAttribute(ATTR)).thenReturn(granted, fresh);

        assertFalse(service.resolve(request, alice).isPresent());

        assertEquals("the new elevation stays", fresh, sessionAttributes.get(ATTR));
    }

    @Test
    public void aDropThenANewElevationLooksAsBeforeToTheUser() {
        service.elevate(request, "password", "s3cret", null);
        service.drop(request);

        assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());

        assertTrue(service.status(request).isElevated());
    }

    @Test
    public void anElevationEndedForALockedTargetStaysEndedOnceTheTargetIsUnlocked() {
        service.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);
        when(rootNode.isAccountLocked()).thenReturn(true);
        assertFalse(service.resolve(request, alice).isPresent());

        when(rootNode.isAccountLocked()).thenReturn(false);
        writeBack(granted);

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void anElevationEndedForALockedUserStaysEndedOnceTheUserIsUnlocked() {
        service.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);
        when(aliceNode.isAccountLocked()).thenReturn(true);
        assertFalse(service.resolve(request, alice).isPresent());

        when(aliceNode.isAccountLocked()).thenReturn(false);
        writeBack(granted);

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void anElevationEndedWhenTheUserLeftTheGroupStaysEndedWhenTheUserComesBack() {
        service.configure(rules("rule.ops.groups", "sudoers"));
        when(groupManager.isMember("alice", null, "sudoers", null)).thenReturn(true);
        service.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);
        when(groupManager.isMember("alice", null, "sudoers", null)).thenReturn(false);
        assertFalse(service.resolve(request, alice).isPresent());

        when(groupManager.isMember("alice", null, "sudoers", null)).thenReturn(true);
        writeBack(granted);

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void anElevationEndedForAnotherSessionUserStaysEndedForTheUserOfTheElevation() {
        service.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);
        JahiaUser bob = user("bob", "/users/cd/bob", false);
        assertFalse(service.resolve(request, bob).isPresent());

        writeBack(granted);

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void anElevationGrantedTooFarInTheFutureStaysEndedWhenTheClockCatchesUp() {
        Elevation granted = aGrant();
        long future = now + ElevationService.CLOCK_TOLERANCE_MILLIS + 1_000L;
        Elevation ahead = new Elevation(ALICE_PATH, ROOT_PATH, future, future + 900_000L, "admins", "password",
                new Elevation.Stamp(granted.getGeneration(), granted.getEpoch()));
        writeBack(ahead.encode());
        assertFalse(service.resolve(request, alice).isPresent());

        now = future;
        writeBack(ahead.encode());

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void anElevationThatExpiredIsNotRememberedButStaysExpired() {
        service.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);
        now += 900_000L;
        assertFalse(service.resolve(request, alice).isPresent());

        writeBack(granted);

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void aRecordWrittenBackAfterARevocationIsRefused() {
        service.elevate(request, "password", "s3cret", null);
        Object granted = sessionAttributes.get(ATTR);

        service.revokeAll();
        writeBack(granted);

        assertFalse(service.resolve(request, alice).isPresent());
    }

    @Test
    public void aRecordOfTheEarlierVersionEndsOnce() {
        service.elevate(request, "password", "s3cret", null);
        Elevation granted = Elevation.decode((String) sessionAttributes.get(ATTR)).orElseThrow();
        String earlier = String.join("|", "v2", granted.getRealUserPath(), granted.getTargetUserPath(),
                Long.toString(granted.getGrantedAt()), Long.toString(granted.getExpiresAt()), granted.getRuleId(),
                granted.getProof(), granted.getGeneration(), Long.toString(granted.getEpoch()));
        writeBack(earlier);

        assertFalse(service.resolve(request, alice).isPresent());
        assertFalse(sessionAttributes.containsKey(ATTR));
    }

    /** @return what a grant writes now, with the revision and the epoch of the service; the session keeps none */
    private Elevation aGrant() {
        service.elevate(request, "password", "s3cret", null);
        Elevation granted = Elevation.decode((String) sessionAttributes.get(ATTR)).orElseThrow();
        sessionAttributes.remove(ATTR);
        return granted;
    }

    @Test
    public void exposesTheCurrentSettings() {
        assertEquals(1, service.getSettings().getRules().size());
        assertTrue(service.getSettings().isEnabled());
    }
}
