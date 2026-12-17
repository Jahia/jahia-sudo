package org.jahia.community.sudo.proof;

import org.jahia.modules.upa.mfa.extensions.MfaStepUpVerifier;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TotpProofVerifierTest {

    private static final String ALICE_PATH = "/users/ab/cd/alice";
    /** The elevation service only trusts an authenticator enrolled before this instant. */
    private static final long ENROLLED_BEFORE = 400_000L;

    private TotpProofVerifier verifier;
    private MfaStepUpVerifier stepUp;
    private JahiaUserManagerService userManager;
    private JCRUserNode alice;

    @Before
    public void setUp() {
        stepUp = mock(MfaStepUpVerifier.class);
        userManager = mock(JahiaUserManagerService.class);
        alice = user("alice", ALICE_PATH);
        when(userManager.lookupUser("alice")).thenReturn(alice);
        when(stepUp.verifyAndConsume("alice", "123456", ENROLLED_BEFORE)).thenReturn(true);

        verifier = new TotpProofVerifier();
        verifier.setStepUpVerifier(stepUp);
        verifier.setUserManager(userManager);
    }

    private static JCRUserNode user(String name, String path) {
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.getName()).thenReturn(name);
        when(user.getPath()).thenReturn(path);
        return user;
    }

    @Test
    public void itsTypeIsTotp() {
        assertEquals("totp", verifier.getType());
    }

    @Test
    public void acceptsACodeThatTheMfaModuleConsumes() {
        assertTrue(verifier.verify(alice, "123456", ENROLLED_BEFORE));
    }

    @Test
    public void givesTheInstantOfTheElevationServiceToTheMfaModule() {
        // The MFA module refuses an authenticator that was enrolled at or after this instant.
        verifier.verify(alice, "123456", ENROLLED_BEFORE);

        verify(stepUp).verifyAndConsume("alice", "123456", ENROLLED_BEFORE);
    }

    @Test
    public void refusesACodeOfAnAuthenticatorThatIsTooRecentForTheElevationService() {
        // The mock accepts the code for ENROLLED_BEFORE only, as the MFA module would for an old factor.
        assertFalse(verifier.verify(alice, "123456", ENROLLED_BEFORE - 1));
    }

    @Test
    public void refusesACodeThatTheMfaModuleRefuses() {
        assertFalse(verifier.verify(alice, "000000", ENROLLED_BEFORE));
    }

    @Test
    public void neverChecksASiteUserAgainstTheDeviceOfAGlobalUserOfTheSameName() {
        // The MFA module holds factors for global users only and finds them by name.
        JCRUserNode siteAlice = user("alice", "/sites/acme/users/alice");

        assertFalse(verifier.verify(siteAlice, "123456", ENROLLED_BEFORE));

        verify(stepUp, never()).verifyAndConsume(anyString(), anyString(), anyLong());
    }

    @Test
    public void refusesWhenTheNameResolvesToAnotherGlobalUser() {
        // Two user providers can hold the same name; the global lookup returns only one of them.
        JCRUserNode ldapAlice = user("alice", "/users/providers/ldap/alice");

        assertFalse(verifier.verify(ldapAlice, "123456", ENROLLED_BEFORE));

        verify(stepUp, never()).verifyAndConsume(anyString(), anyString(), anyLong());
    }

    @Test
    public void refusesWhenTheNameResolvesToNobody() {
        when(userManager.lookupUser("alice")).thenReturn(null);

        assertFalse(verifier.verify(alice, "123456", ENROLLED_BEFORE));

        verify(stepUp, never()).verifyAndConsume(anyString(), anyString(), anyLong());
    }

    @Test
    public void refusesMissingInput() {
        assertFalse(verifier.verify(null, "123456", ENROLLED_BEFORE));
        assertFalse(verifier.verify(alice, null, ENROLLED_BEFORE));
        assertFalse(verifier.verify(alice, "", ENROLLED_BEFORE));

        verify(stepUp, never()).verifyAndConsume(anyString(), anyString(), anyLong());
    }

    @Test
    public void anMfaModuleThatDoesNotFitCountsAsARefusal() {
        // The import of the MFA package is optional and dynamic: a bundle that was removed, or one
        // with another version of the interface, fails with a linkage error, not with an exception.
        when(stepUp.verifyAndConsume("alice", "123456", ENROLLED_BEFORE)).thenThrow(new AbstractMethodError("old MFA"));
        assertFalse(verifier.verify(alice, "123456", ENROLLED_BEFORE));

        org.mockito.Mockito.reset(stepUp);
        when(stepUp.verifyAndConsume("alice", "123456", ENROLLED_BEFORE))
                .thenThrow(new NoClassDefFoundError("org/jahia/modules/upa/mfa/extensions/MfaStepUpVerifier"));
        assertFalse(verifier.verify(alice, "123456", ENROLLED_BEFORE));
    }

    @Test
    public void aFailureOfTheMfaModuleCountsAsARefusal() {
        when(stepUp.verifyAndConsume("alice", "123456", ENROLLED_BEFORE)).thenThrow(new IllegalStateException("boom"));

        assertFalse(verifier.verify(alice, "123456", ENROLLED_BEFORE));
    }
}
