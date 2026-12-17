package org.jahia.community.sudo.proof;

import org.jahia.services.content.decorator.JCRUserNode;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PasswordProofVerifierTest {

    private final PasswordProofVerifier verifier = new PasswordProofVerifier();

    @Test
    public void itsTypeIsPassword() {
        assertEquals("password", verifier.getType());
    }

    @Test
    public void acceptsThePasswordThatTheUserNodeAccepts() {
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("s3cret")).thenReturn(true);

        assertTrue(verifier.verify(user, "s3cret"));
    }

    @Test
    public void refusesAPasswordThatTheUserNodeRefuses() {
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("wrong")).thenReturn(false);

        assertFalse(verifier.verify(user, "wrong"));
    }

    @Test
    public void refusesAnEmptyPasswordWithoutAskingTheUserNode() {
        JCRUserNode user = mock(JCRUserNode.class);

        assertFalse(verifier.verify(user, ""));
        assertFalse(verifier.verify(user, null));
        verify(user, never()).verifyPassword(anyString());
    }

    @Test
    public void refusesWhenThereIsNoUser() {
        assertFalse(verifier.verify(null, "s3cret"));
    }

    @Test
    public void aFailureOfTheUserStoreCountsAsARefusal() {
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("s3cret")).thenThrow(new IllegalStateException("directory down"));

        assertFalse(verifier.verify(user, "s3cret"));
    }
}
