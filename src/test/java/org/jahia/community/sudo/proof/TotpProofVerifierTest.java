package org.jahia.community.sudo.proof;

import org.jahia.modules.upa.mfa.extensions.MfaStepUpVerifier;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TotpProofVerifierTest {

    private static final String ALICE_PATH = "/users/ab/cd/alice";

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
        when(stepUp.verifyAndConsume("alice", "123456")).thenReturn(true);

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
        assertTrue(verifier.verify(alice, "123456"));
    }

    @Test
    public void refusesACodeThatTheMfaModuleRefuses() {
        assertFalse(verifier.verify(alice, "000000"));
    }

    @Test
    public void neverChecksASiteUserAgainstTheDeviceOfAGlobalUserOfTheSameName() {
        // The MFA module holds factors for global users only and finds them by name.
        JCRUserNode siteAlice = user("alice", "/sites/acme/users/alice");

        assertFalse(verifier.verify(siteAlice, "123456"));

        verify(stepUp, never()).verifyAndConsume(anyString(), anyString());
    }

    @Test
    public void refusesWhenTheNameResolvesToAnotherGlobalUser() {
        // Two user providers can hold the same name; the global lookup returns only one of them.
        JCRUserNode ldapAlice = user("alice", "/users/providers/ldap/alice");

        assertFalse(verifier.verify(ldapAlice, "123456"));

        verify(stepUp, never()).verifyAndConsume(anyString(), anyString());
    }

    @Test
    public void refusesWhenTheNameResolvesToNobody() {
        when(userManager.lookupUser("alice")).thenReturn(null);

        assertFalse(verifier.verify(alice, "123456"));

        verify(stepUp, never()).verifyAndConsume(anyString(), anyString());
    }

    @Test
    public void refusesMissingInput() {
        assertFalse(verifier.verify(null, "123456"));
        assertFalse(verifier.verify(alice, null));
        assertFalse(verifier.verify(alice, ""));

        verify(stepUp, never()).verifyAndConsume(anyString(), anyString());
    }

    @Test
    public void aFailureOfTheMfaModuleCountsAsARefusal() {
        when(stepUp.verifyAndConsume("alice", "123456")).thenThrow(new IllegalStateException("boom"));

        assertFalse(verifier.verify(alice, "123456"));
    }
}
