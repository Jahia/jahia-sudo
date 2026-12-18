package org.jahia.community.sudo.rootlogin;

import org.jahia.community.sudo.config.SudoSettings;
import org.junit.Before;
import org.junit.Test;

import org.jahia.api.Constants;
import org.jahia.services.usermanager.JahiaUser;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class RootLoginGateTest {

    private static final String TOMCAT_FORWARDED = "org.apache.tomcat.request.forwarded";

    private HttpServletRequest request;

    @Before
    public void setUp() {
        request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("203.0.113.7");
    }

    private static RootLoginSettings settings(String... keyValues) {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.admins.groups", "sudoers");
        for (int i = 0; i < keyValues.length; i += 2) {
            properties.put(keyValues[i], keyValues[i + 1]);
        }
        return SudoSettings.fromProperties(properties).getRootLogin();
    }

    private void header(String name, String... lines) {
        when(request.getHeaders(name))
                .thenAnswer(call -> java.util.Collections.enumeration(java.util.Arrays.asList(lines)));
    }

    private void loginForm(String username) {
        when(request.getParameter("doLogin")).thenReturn("true");
        when(request.getParameter("username")).thenReturn(username);
        when(request.getParameter("password")).thenReturn("whatever");
    }

    private static JahiaUser user(boolean isRoot) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.isRoot()).thenReturn(isRoot);
        return user;
    }

    private static String basic(String credentials) {
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------ is the door closed?

    @Test
    public void rootMayLogInDirectlyByDefault() {
        assertFalse(RootLoginGate.isBlocked(settings(), request));
    }

    @Test
    public void blocksEveryClientWhenDeniedWithoutAnAllowList() {
        assertTrue(RootLoginGate.isBlocked(settings("rootLogin", "deny"), request));
    }

    @Test
    public void letsAnAllowedAddressThrough() {
        RootLoginSettings settings = settings("rootLogin", "deny", "rootLogin.allowedIps", "203.0.113.0/24");

        assertFalse(RootLoginGate.isBlocked(settings, request));

        when(request.getRemoteAddr()).thenReturn("198.51.100.1");
        assertTrue(RootLoginGate.isBlocked(settings, request));
    }

    @Test
    public void ignoresTheForwardedHeaderByDefaultBecauseAClientCanForgeIt() {
        RootLoginSettings settings = settings("rootLogin", "deny", "rootLogin.allowedIps", "127.0.0.1");
        header("X-Forwarded-For", "127.0.0.1");

        assertTrue(RootLoginGate.isBlocked(settings, request));
    }

    @Test
    public void readsTheAddressInTheHeaderThatTheOperatorNames() {
        RootLoginSettings settings = settings("rootLogin", "deny", "rootLogin.allowedIps", "192.0.2.10",
                "rootLogin.clientIpHeader", "X-Real-IP");
        header("X-Real-IP", "192.0.2.10");

        assertFalse(RootLoginGate.isBlocked(settings, request));

        when(request.getHeaders("X-Real-IP")).thenReturn(null);
        when(request.getRemoteAddr()).thenReturn("192.0.2.10");
        assertTrue("without the header, the address of the peer does not count: it can be the proxy",
                RootLoginGate.isBlocked(settings, request));
    }

    @Test
    public void allowsNoAddressWhileTheSettingOfTheAddressCannotBeRead() {
        // The allow-list holds the address of the peer, which would be the proxy behind a proxy.
        RootLoginSettings settings = settings("rootLogin", "deny", "rootLogin.allowedIps", "192.0.2.10",
                "rootLogin.clientIpHeader", "X-Real-IP", "rootLogin.clientIpPosition", "middle");
        header("X-Real-IP", "192.0.2.10");
        when(request.getRemoteAddr()).thenReturn("192.0.2.10");

        assertTrue(RootLoginGate.isBlocked(settings, request));
    }

    @Test
    public void anAddressThatAClientPutFirstInTheHeaderDoesNotOpenTheDoor() {
        // The proxy adds the address that it saw after what the client sent.
        RootLoginSettings settings = settings("rootLogin", "deny", "rootLogin.allowedIps", "127.0.0.1",
                "rootLogin.clientIpHeader", "X-Forwarded-For");
        header("X-Forwarded-For", "127.0.0.1, 198.51.100.7");

        assertTrue(RootLoginGate.isBlocked(settings, request));
    }

    @Test
    public void distrustsAnAddressThatTheContainerAlreadyTookFromAHeader() {
        // Tomcat's RemoteIpValve replaces the peer address with the forwarded one and keeps no
        // copy of the real peer. Such an address is as forgeable as the header: not allowed.
        RootLoginSettings settings = settings("rootLogin", "deny", "rootLogin.allowedIps", "203.0.113.7");
        when(request.getAttribute(TOMCAT_FORWARDED)).thenReturn(Boolean.TRUE);

        assertTrue(RootLoginGate.isBlocked(settings, request));
    }

    @Test
    public void whenTheAddressCannotBeReadRootStaysOut() {
        // Only root is concerned, and only when the operator asked for the block.
        when(request.getRemoteAddr()).thenThrow(new IllegalStateException("boom"));

        assertTrue(RootLoginGate.isBlocked(settings("rootLogin", "deny", "rootLogin.allowedIps", "203.0.113.7"), request));
        assertFalse(RootLoginGate.isBlocked(settings(), request));
        assertFalse(RootLoginGate.isBlocked(null, request));
    }

    // ------------------------------------------------------------ does the request ask for root?

    @Test
    public void seesALoginFormThatNamesRoot() {
        loginForm("root");

        assertEquals("form", RootLoginGate.rootCredentialsIn(request, "root"));
    }

    @Test
    public void seesALoginPostedToTheLoginServlet() {
        loginForm(" Root ");
        when(request.getParameter("doLogin")).thenReturn(null);
        when(request.getServletPath()).thenReturn("/cms");
        when(request.getPathInfo()).thenReturn("/login");

        assertEquals("form", RootLoginGate.rootCredentialsIn(request, "root"));
    }

    @Test
    public void aUsernameParameterOutsideALoginIsNotALogin() {
        loginForm("root");
        when(request.getParameter("doLogin")).thenReturn(null);
        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));

        when(request.getParameter("doLogin")).thenReturn("false");
        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));

        when(request.getParameter("doLogin")).thenReturn("1");
        assertEquals("form", RootLoginGate.rootCredentialsIn(request, "root"));
    }

    @Test
    public void aLoginPageThatOnlyCarriesANameIsNotALogin() {
        // The core authenticates only when both the name and the password are sent.
        loginForm("root");
        when(request.getParameter("password")).thenReturn(null);

        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));
    }

    @Test
    public void aLoginOfAnotherUserIsNotConcerned() {
        loginForm("alice");

        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));
    }

    @Test
    public void seesABasicHeaderThatNamesRoot() {
        when(request.getHeader("Authorization")).thenReturn(basic("root:whatever"));

        assertEquals("basic", RootLoginGate.rootCredentialsIn(request, "root"));
    }

    @Test
    public void usesTheRealNameOfTheRootAccount() {
        when(request.getHeader("Authorization")).thenReturn(basic("superadmin:pw"));

        assertEquals("basic", RootLoginGate.rootCredentialsIn(request, "superadmin"));
        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));
    }

    @Test
    public void aBasicHeaderOfAnotherUserOrThatCannotBeReadIsNotConcerned() {
        when(request.getHeader("Authorization")).thenReturn(basic("alice:root"));
        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));

        when(request.getHeader("Authorization")).thenReturn("Basic %%%not-base64%%%");
        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));

        when(request.getHeader("Authorization")).thenReturn(basic("no-colon"));
        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));

        when(request.getHeader("Authorization")).thenReturn("Bearer abc");
        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));
    }

    @Test
    public void readsABasicHeaderAsTheCoreDoes() {
        // The core decoder skips characters that are not Base64 and accepts the URL-safe alphabet.
        String encoded = Base64.getEncoder().encodeToString("root:pw".getBytes(StandardCharsets.UTF_8));

        when(request.getHeader("Authorization")).thenReturn("basic  " + encoded.substring(0, 3) + " \n" + encoded.substring(3));
        assertEquals("basic", RootLoginGate.rootCredentialsIn(request, "root"));

        String urlSafe = Base64.getUrlEncoder().encodeToString("r\u00ff\u00fet:pw".getBytes(StandardCharsets.ISO_8859_1));
        when(request.getHeader("Authorization")).thenReturn("Basic " + urlSafe);
        assertEquals("basic", RootLoginGate.rootCredentialsIn(request,
                new String("r\u00ff\u00fet".getBytes(StandardCharsets.ISO_8859_1), java.nio.charset.Charset.defaultCharset())));
    }

    @Test
    public void seesRootInABasicHeaderThatOnlyTheLenientDecoderOfTheCoreAccepts() {
        // The decoder of the core stops at the padding and drops a last group that is not
        // complete. A strict decoder refuses both headers, and the core would then go on and
        // check the password of root.
        String padded = Base64.getEncoder().encodeToString("root:pw".getBytes(StandardCharsets.UTF_8));
        when(request.getHeader("Authorization")).thenReturn("Basic " + padded + "A");
        assertEquals("basic", RootLoginGate.rootCredentialsIn(request, "root"));

        String unpadded = Base64.getEncoder().encodeToString("root:pass".getBytes(StandardCharsets.UTF_8));
        when(request.getHeader("Authorization")).thenReturn("Basic " + unpadded + "A");
        assertEquals("basic", RootLoginGate.rootCredentialsIn(request, "root"));
    }

    @Test
    public void aBasicHeaderWithNothingAfterTheSchemeIsNotConcerned() {
        when(request.getHeader("Authorization")).thenReturn("Basic ");
        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));

        when(request.getHeader("Authorization")).thenReturn("Basic");
        assertNull(RootLoginGate.rootCredentialsIn(request, "root"));
    }

    // ------------------------------------------------------------ the session of root

    @Test
    public void endsASessionThatHoldsRoot() {
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        JahiaUser stored = user(true);
        when(session.getAttribute(Constants.SESSION_USER)).thenReturn(stored);

        assertTrue(RootLoginGate.endRootSession(request));

        verify(session).invalidate();
    }

    @Test
    public void leavesTheSessionOfAnotherUserAlone() {
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        JahiaUser stored = user(false);
        when(session.getAttribute(Constants.SESSION_USER)).thenReturn(stored);

        assertFalse(RootLoginGate.endRootSession(request));

        verify(session, never()).invalidate();
    }

    @Test
    public void neverCreatesASessionToEndIt() {
        assertFalse(RootLoginGate.endRootSession(request));

        verify(request, never()).getSession();
        verify(request, never()).getSession(true);
    }

    @Test
    public void aSessionThatAlreadyEndedIsNotAnError() {
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(Constants.SESSION_USER)).thenThrow(new IllegalStateException("invalidated"));

        assertFalse(RootLoginGate.endRootSession(request));
    }

    @Test
    public void nothingIsFoundWithoutTheNameOfTheRootAccount() {
        when(request.getHeader("Authorization")).thenReturn(basic("root:pw"));

        assertNull(RootLoginGate.rootCredentialsIn(request, null));
    }
}
