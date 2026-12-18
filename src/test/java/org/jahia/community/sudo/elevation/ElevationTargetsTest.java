package org.jahia.community.sudo.elevation;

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
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What the user interface asks before it offers an elevation: the targets and the proofs that
 * the rules give to the real user of the session.
 */
public class ElevationTargetsTest {

    private static final String ALICE_PATH = "/users/ab/alice";
    private static final String ROOT_PATH = "/users/root";

    private ElevationService service;
    private JahiaUserManagerService userManager;
    private ProofVerifier passwordVerifier;
    private HttpServletRequest request;
    private Map<String, Object> sessionAttributes;
    private JahiaUser alice;
    private JCRUserNode aliceNode;
    private JahiaUser rootUser;

    @Before
    public void setUp() {
        userManager = mock(JahiaUserManagerService.class);
        passwordVerifier = mock(ProofVerifier.class);
        when(passwordVerifier.getType()).thenReturn("password");
        when(passwordVerifier.verify(any(), eq("s3cret"), anyLong())).thenReturn(true);

        alice = user("alice", ALICE_PATH, false);
        aliceNode = mock(JCRUserNode.class);
        when(aliceNode.getPath()).thenReturn(ALICE_PATH);
        when(userManager.lookupUserByPath(ALICE_PATH)).thenReturn(aliceNode);
        rootUser = user("root", ROOT_PATH, true);
        JCRUserNode rootNode = mock(JCRUserNode.class);
        when(rootNode.getPath()).thenReturn(ROOT_PATH);
        when(rootNode.getJahiaUser()).thenReturn(rootUser);
        when(userManager.lookupRootUser()).thenReturn(rootNode);
        when(userManager.lookupUserByPath(ROOT_PATH)).thenReturn(rootNode);

        sessionAttributes = new HashMap<>();
        HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(anyString())).thenAnswer(i -> sessionAttributes.get(i.<String>getArgument(0)));
        doAnswer(i -> sessionAttributes.put(i.getArgument(0), i.getArgument(1)))
                .when(session).setAttribute(anyString(), any());
        doAnswer(i -> sessionAttributes.remove(i.<String>getArgument(0))).when(session).removeAttribute(anyString());
        when(session.getCreationTime()).thenReturn(0L);
        request = mock(HttpServletRequest.class);
        when(request.getSession(false)).thenReturn(session);
        when(request.getRemoteAddr()).thenReturn("192.0.2.10");
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(alice);

        service = new ElevationService();
        service.setClock(() -> 1_000_000L);
        service.setUserManager(userManager);
        service.setGroupManager(mock(JahiaGroupManagerService.class));
        service.addVerifier(passwordVerifier);
        service.configure(properties("rule.admins.users", "alice"));
    }

    private static JahiaUser user(String name, String path, boolean root) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn(name);
        when(user.getLocalPath()).thenReturn(path);
        when(user.isRoot()).thenReturn(root);
        return user;
    }

    private static Map<String, Object> properties(String... keyValues) {
        Map<String, Object> properties = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            properties.put(keyValues[i], keyValues[i + 1]);
        }
        return properties;
    }

    private static List<String> names(List<ElevationTarget> targets) {
        return targets.stream().map(ElevationTarget::getName).collect(Collectors.toList());
    }

    @Test
    public void givesTheTargetTheProofAndTheDurationOfTheRuleThatNamesTheUser() {
        service.configure(properties("rule.admins.users", "alice", "elevation.durationSeconds", "600"));

        List<ElevationTarget> targets = service.targets(request);

        assertEquals(1, targets.size());
        ElevationTarget root = targets.get(0);
        assertEquals("root", root.getName());
        assertEquals(600L, root.getDurationSeconds());
        assertEquals(1, root.getProofs().size());
        assertEquals("password", root.getProofs().get(0).getType());
        assertTrue(root.getProofs().get(0).isAvailable());
    }

    @Test
    public void tellsWhichProofsTheServerCannotCheck() {
        service.configure(properties("rule.admins.users", "alice", "rule.admins.proofs", "password,totp"));

        List<ProofOption> proofs = service.targets(request).get(0).getProofs();

        assertEquals("password", proofs.get(0).getType());
        assertTrue(proofs.get(0).isAvailable());
        assertEquals("totp", proofs.get(1).getType());
        assertFalse(proofs.get(1).isAvailable());
    }

    @Test
    public void givesEachTargetOfTheRulesThatNameTheUser() {
        for (String name : new String[]{"deployer", "auditor"}) {
            JahiaUser account = user(name, "/users/" + name, false);
            JCRUserNode node = mock(JCRUserNode.class);
            when(node.getPath()).thenReturn("/users/" + name);
            when(node.getJahiaUser()).thenReturn(account);
            when(userManager.lookupUser(name)).thenReturn(node);
        }
        service.configure(properties("rule.a.users", "alice", "rule.b.users", "alice", "rule.b.target", "deployer",
                "rule.c.users", "bob", "rule.c.target", "auditor"));

        assertEquals(List.of("root", "deployer"), names(service.targets(request)));
    }

    @Test
    public void leavesOutATargetThatElevateWouldRefuseWhateverTheProof() {
        JahiaUser deployerUser = user("deployer", "/users/deployer", false);
        JCRUserNode deployer = mock(JCRUserNode.class);
        when(deployer.getPath()).thenReturn("/users/deployer");
        when(deployer.getJahiaUser()).thenReturn(deployerUser);
        when(deployer.isAccountLocked()).thenReturn(true);
        when(userManager.lookupUser("deployer")).thenReturn(deployer);
        JCRUserNode aliceAsTarget = mock(JCRUserNode.class);
        when(aliceAsTarget.getPath()).thenReturn(ALICE_PATH);
        when(aliceAsTarget.getJahiaUser()).thenReturn(alice);
        when(userManager.lookupUser("alice")).thenReturn(aliceAsTarget);
        service.configure(properties("rule.a.users", "alice", "rule.b.users", "alice", "rule.b.target", "deployer",
                "rule.c.users", "alice", "rule.c.target", "alice",
                "rule.e.users", "alice", "rule.e.target", "ghost"));

        // Locked, the user itself, an account that does not exist: elevate refuses each of them.
        assertEquals(List.of("root"), names(service.targets(request)));
        assertEquals(ElevationError.TARGET_UNAVAILABLE,
                service.elevate(request, "password", "s3cret", "deployer").getError());
        assertEquals(ElevationError.NOT_ALLOWED, service.elevate(request, "password", "s3cret", "alice").getError());
    }

    @Test
    public void givesNothingToAUserThatNoRuleNames() {
        service.configure(properties("rule.admins.users", "bob", "rule.admins.proofs", "password,totp"));

        assertTrue(service.targets(request).isEmpty());
    }

    @Test
    public void givesNothingToAnAnonymousRequestOrToARequestWithoutASessionSignIn() {
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(null);

        assertTrue(service.targets(request).isEmpty());
    }

    @Test
    public void givesNothingWithoutAnHttpSession() {
        when(request.getSession(false)).thenReturn(null);

        assertTrue(service.targets(request).isEmpty());
    }

    @Test
    public void givesNothingWhenTheSessionEnded() {
        when(request.getSession(false)).thenThrow(new IllegalStateException("invalidated"));

        assertTrue(service.targets(request).isEmpty());
    }

    @Test
    public void givesNothingToRoot() {
        service.configure(properties("rule.admins.users", "root"));
        when(request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER)).thenReturn(rootUser);

        assertTrue(service.targets(request).isEmpty());
    }

    @Test
    public void givesNothingWhenTheModuleIsDisabled() {
        service.configure(properties("enabled", "false", "rule.admins.users", "alice"));

        assertTrue(service.targets(request).isEmpty());
    }

    @Test
    public void givesNothingWhenTheRealAccountIsLocked() {
        when(aliceNode.isAccountLocked()).thenReturn(true);

        assertTrue(service.targets(request).isEmpty());
    }

    @Test
    public void answersForTheRealUserDuringAnElevation() {
        assertTrue(service.elevate(request, "password", "s3cret", null).isSuccess());

        // During the elevation, the request runs as root, but the session still holds alice.
        List<ElevationTarget> targets = service.targets(request);

        assertEquals(List.of("root"), names(targets));
    }

    @Test
    public void checksNoProofAndCountsNoAttempt() {
        for (int i = 0; i < 10; i++) {
            service.targets(request);
        }

        verify(passwordVerifier, never()).verify(any(), anyString(), anyLong());
        // Three wrong proofs are still allowed: the questions counted for nothing.
        for (int i = 0; i < 3; i++) {
            assertEquals(ElevationError.PROOF_FAILED, service.elevate(request, "password", "wrong", null).getError());
        }
    }

    @Test
    public void writesNothingInTheAuditLog() {
        AuditTrail trail = AuditTrail.open();
        try {
            service.targets(request);
            service.configure(properties("rule.admins.users", "bob"));
            service.targets(request);

            assertTrue(trail.lines().isEmpty());
        } finally {
            trail.close();
        }
    }

    @Test(expected = UnsupportedOperationException.class)
    public void theAnswerCannotBeChanged() {
        service.targets(request).get(0).getProofs().clear();
    }
}
