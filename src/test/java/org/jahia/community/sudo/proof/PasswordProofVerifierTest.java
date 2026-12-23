package org.jahia.community.sudo.proof;

import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.content.interceptor.UserPasswordUpdateInterceptor;
import org.jahia.settings.SettingsBean;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PasswordProofVerifierTest {

    /** The password proof does not depend on it: a password has no enrollment date. */
    private static final long ANY_INSTANT = 400_000L;

    private final PasswordProofVerifier verifier = new PasswordProofVerifier();
    private MockedStatic<SettingsBean> settingsBean;
    private SettingsBean settings;

    @Before
    public void setUp() {
        settings = mock(SettingsBean.class);
        // The default of Jahia: a user must give the current password to set a new one.
        when(settings.isUserPasswordUpdateRequiringPreviousPassword()).thenReturn(true);
        settingsBean = mockStatic(SettingsBean.class);
        settingsBean.when(SettingsBean::getInstance).thenReturn(settings);
    }

    @After
    public void tearDown() {
        settingsBean.close();
    }

    @Test
    public void itsTypeIsPassword() {
        assertEquals("password", verifier.getType());
    }

    @Test
    public void acceptsThePasswordThatTheUserNodeAccepts() {
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("s3cret")).thenReturn(true);

        assertTrue(verifier.verify(user, "s3cret", ANY_INSTANT));
    }

    @Test
    public void refusesAPasswordThatTheUserNodeRefuses() {
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("wrong")).thenReturn(false);

        assertFalse(verifier.verify(user, "wrong", ANY_INSTANT));
    }

    @Test
    public void refusesAnEmptyPasswordWithoutAskingTheUserNode() {
        JCRUserNode user = mock(JCRUserNode.class);

        assertFalse(verifier.verify(user, "", ANY_INSTANT));
        assertFalse(verifier.verify(user, null, ANY_INSTANT));
        verify(user, never()).verifyPassword(anyString());
    }

    @Test
    public void refusesWhenThereIsNoUser() {
        assertFalse(verifier.verify(null, "s3cret", ANY_INSTANT));
    }

    @Test
    public void aFailureOfTheUserStoreCountsAsARefusal() {
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("s3cret")).thenThrow(new IllegalStateException("directory down"));

        assertFalse(verifier.verify(user, "s3cret", ANY_INSTANT));
    }

    @Test
    public void refusesEveryPasswordWhenJahiaLetsAUserSetANewPasswordWithoutTheCurrentOne() {
        // Whoever holds the session could then choose the password, and the password would prove
        // nothing more than the session.
        when(settings.isUserPasswordUpdateRequiringPreviousPassword()).thenReturn(false);
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("s3cret")).thenReturn(true);

        assertFalse(verifier.verify(user, "s3cret", ANY_INSTANT));

        verify(user, never()).verifyPassword(anyString());
    }

    @Test
    public void refusesEveryPasswordWhenTheSettingsOfJahiaCannotBeRead() {
        settingsBean.when(SettingsBean::getInstance).thenReturn(null);
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("s3cret")).thenReturn(true);

        assertFalse(verifier.verify(user, "s3cret", ANY_INSTANT));

        verify(user, never()).verifyPassword(anyString());
    }

    // -------------------- the authorization to change a password, that a check of the password gives to the thread

    private MockedStatic<UserPasswordUpdateInterceptor> interceptor() {
        return mockStatic(UserPasswordUpdateInterceptor.class);
    }

    @Test
    public void withdrawsTheAuthorizationToChangeAPasswordAfterAGoodPassword() {
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("s3cret")).thenReturn(true);
        try (MockedStatic<UserPasswordUpdateInterceptor> mocked = interceptor()) {
            assertTrue(verifier.verify(user, "s3cret", ANY_INSTANT));

            mocked.verify(UserPasswordUpdateInterceptor::clearPasswordUpdateAuthorization);
        }
    }

    @Test
    public void withdrawsTheAuthorizationToChangeAPasswordAfterAWrongPassword() {
        JCRUserNode user = mock(JCRUserNode.class);
        try (MockedStatic<UserPasswordUpdateInterceptor> mocked = interceptor()) {
            assertFalse(verifier.verify(user, "wrong", ANY_INSTANT));

            mocked.verify(UserPasswordUpdateInterceptor::clearPasswordUpdateAuthorization);
        }
    }

    @Test
    public void withdrawsTheAuthorizationToChangeAPasswordWhenTheCheckFails() {
        JCRUserNode user = mock(JCRUserNode.class);
        when(user.verifyPassword("s3cret")).thenThrow(new IllegalStateException("directory down"));
        try (MockedStatic<UserPasswordUpdateInterceptor> mocked = interceptor()) {
            assertFalse(verifier.verify(user, "s3cret", ANY_INSTANT));

            mocked.verify(UserPasswordUpdateInterceptor::clearPasswordUpdateAuthorization);
        }
    }
}
