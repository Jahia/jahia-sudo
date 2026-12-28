package org.jahia.community.sudo.valve;

import org.jahia.api.Constants;
import org.jahia.community.sudo.audit.PostedEvents;
import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.elevation.ActiveElevation;
import org.jahia.community.sudo.elevation.Elevation;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.params.valves.AuthValveContext;
import org.jahia.pipelines.Pipeline;
import org.jahia.pipelines.valves.Valve;
import org.jahia.pipelines.valves.ValveContext;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.usermanager.JahiaUser;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SudoAuthValveTest {

    private SudoAuthValve valve;
    private Pipeline pipeline;
    private ElevationService elevationService;
    private AuthValveContext authContext;
    private ValveContext valveContext;
    private HttpServletRequest request;
    private JCRSessionFactory sessionFactory;
    private JahiaUser alice;
    private JahiaUser root;
    private JahiaUserManagerService userManager;

    @Before
    public void setUp() {
        pipeline = mock(Pipeline.class);
        when(pipeline.getValves()).thenReturn(new Valve[0]);
        elevationService = mock(ElevationService.class);
        authContext = mock(AuthValveContext.class);
        valveContext = mock(ValveContext.class);
        request = mock(HttpServletRequest.class);
        sessionFactory = mock(JCRSessionFactory.class);
        alice = user("alice");
        root = user("root");

        when(authContext.getRequest()).thenReturn(request);
        when(authContext.getSessionFactory()).thenReturn(sessionFactory);
        when(authContext.isAuthRetrievedFromSession()).thenReturn(true);
        when(sessionFactory.getCurrentUser()).thenReturn(alice);
        when(elevationService.resolve(any(), any())).thenReturn(Optional.empty());
        when(root.isRoot()).thenReturn(true);
        when(request.getRemoteAddr()).thenReturn("203.0.113.7");
        // The common case: the run of the session filter of the core, which puts its context on
        // the request before it runs the pipeline.
        when(request.getAttribute(AuthValveContext.class.getName())).thenReturn(authContext);
        userManager = mock(JahiaUserManagerService.class);
        when(userManager.getRootUserName()).thenReturn("root");
        configure();

        valve = new SudoAuthValve();
        valve.setAuthPipeline(pipeline);
        valve.setElevationService(elevationService);
        valve.setUserManager(userManager);
    }

    /** One rule leads to root, plus the given properties. */
    private void configure(String... keyValues) {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.admins.groups", "sudoers");
        for (int i = 0; i < keyValues.length; i += 2) {
            properties.put(keyValues[i], keyValues[i + 1]);
        }
        when(elevationService.getSettings()).thenReturn(SudoSettings.fromProperties(properties));
        // The service applies the settings of the direct login of root; these tests are about a node that hears its cluster.
        doAnswer(invocation -> elevationService.getSettings().getRootLogin()).when(elevationService).getRootLogin();
    }

    /** The access check of the system tools runs the pipeline itself, before the session filter. */
    private void runsBeforeTheSessionFilter() {
        when(request.getAttribute(AuthValveContext.class.getName())).thenReturn(null);
    }

    private void postLoginForm(String username) {
        when(request.getParameter("doLogin")).thenReturn("true");
        when(request.getParameter("username")).thenReturn(username);
        when(request.getParameter("password")).thenReturn("a-password");
    }

    private HttpSession sessionOf(JahiaUser user) {
        HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(Constants.SESSION_USER)).thenReturn(user);
        when(request.getSession(false)).thenReturn(session);
        return session;
    }

    private HttpServletResponse responseOfTheRequest() {
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(authContext.getResponse()).thenReturn(response);
        return response;
    }

    private static JahiaUser user(String name) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn(name);
        when(user.getName()).thenReturn(name);
        when(user.getLocalPath()).thenReturn("/users/" + name);
        return user;
    }

    private void elevateAliceToRoot() {
        Elevation elevation = new Elevation("/users/alice", "/users/root", 1L, 2L, "admins", "password",
                new Elevation.Stamp("g", 0L));
        when(elevationService.resolve(request, alice)).thenReturn(Optional.of(new ActiveElevation(elevation, root)));
    }

    @Test
    public void postsTheRefusalOfRootWithoutThePassword() throws Exception {
        PostedEvents posted = new PostedEvents();
        valve.setSecurityEvents(posted.on(System::currentTimeMillis));
        configure("rootLogin", "deny");
        postLoginForm("root");

        valve.invoke(authContext, valveContext);

        assertEquals(List.of("ROOT_LOGIN_REFUSED"), posted.types());
        assertEquals("form", posted.last().get("via"));
        assertEquals("203.0.113.7", posted.last().get("sourceIp"));
        assertFalse(posted.last().toString(), posted.last().toString().contains("a-password"));
    }

    @Test
    public void takesTheFirstPlaceOfThePipelineSoThatItRunsAfterAllTheOthers() {
        valve.activate();

        verify(pipeline).addValve(0, valve);
    }

    @Test
    public void replacesAnEarlierInstanceOfItselfAndLeavesWhenTheModuleStops() {
        SudoAuthValve earlier = new SudoAuthValve();
        earlier.setId(SudoAuthValve.VALVE_ID);
        when(pipeline.getValves()).thenReturn(new Valve[]{earlier});

        valve.activate();
        // same(): two valves that share an identifier are equal for the pipeline
        verify(pipeline).removeValve(same(earlier));

        when(pipeline.getValves()).thenReturn(new Valve[]{valve});
        valve.deactivate();
        verify(pipeline).removeValve(same(valve));
    }

    @Test
    public void letsTheOtherValvesResolveTheUserFirst() throws Exception {
        runsBeforeTheSessionFilter();
        elevateAliceToRoot();

        valve.invoke(authContext, valveContext);

        InOrder order = inOrder(valveContext, sessionFactory);
        order.verify(valveContext).invokeNext(authContext);
        order.verify(sessionFactory).setCurrentUser(root);
    }

    @Test
    public void appliesTheElevationToTheAccessCheckOfTheSystemTools() throws Exception {
        // That check runs the pipeline itself and does not put its context on the request.
        runsBeforeTheSessionFilter();
        elevateAliceToRoot();

        valve.invoke(authContext, valveContext);

        verify(sessionFactory).setCurrentUser(root);
    }

    @Test
    public void theAccessCheckLineHoldsThePathAndOneFieldOfEachKeyWhateverTheUriHolds() throws Exception {
        runsBeforeTheSessionFilter();
        elevateAliceToRoot();
        when(request.getMethod()).thenReturn("GET");
        when(request.getRequestURI()).thenReturn("/a b key=value");
        when(request.getServletPath()).thenReturn("/tools");
        when(request.getPathInfo()).thenReturn("/x key=value");
        AuditTrail trail = AuditTrail.open();
        try {
            valve.invoke(authContext, valveContext);
        } finally {
            trail.close();
        }

        assertEquals(List.of("INFO sudo: ACCESS_CHECK user=alice target=root method=GET "
                + "uri=\"/a b key=value\" mapped-path=\"/tools/x key=value\""), trail.lines());
        assertEquals(List.of("user", "target", "method", "uri", "mapped-path"), AuditTrail.fieldKeys(trail.lines().get(0)));
    }

    @Test
    public void theRootRefusalLineHoldsThePathAndOneFieldOfEachKeyWhateverTheClientWrites() throws Exception {
        configure("rootLogin", "deny", "rootLogin.clientIpHeader", "X-Client");
        postLoginForm("root");
        when(request.getHeaders("X-Client")).thenAnswer(call -> Collections.enumeration(List.of("203.0.113.9 key=value")));
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/a b key=value");
        when(request.getServletPath()).thenReturn("/cms");
        when(request.getPathInfo()).thenReturn("/login key=value");
        AuditTrail trail = AuditTrail.open();
        try {
            valve.invoke(authContext, valveContext);
        } finally {
            trail.close();
        }

        String line = trail.lines().get(0);
        assertTrue(line, line.contains("address=\"203.0.113.9 key=value\""));
        assertTrue(line, line.contains("mapped-path=\"/cms/login key=value\""));
        assertEquals(List.of("via", "address", "remote", "method", "uri", "mapped-path"), AuditTrail.fieldKeys(line));
    }

    @Test
    public void leavesTheRunOfTheCoreSessionFilterAlone() throws Exception {
        // The session filter stores the user it gets in the HTTP session: it must get the real one.
        elevateAliceToRoot();
        when(request.getAttribute(AuthValveContext.class.getName())).thenReturn(authContext);

        valve.invoke(authContext, valveContext);

        verify(valveContext).invokeNext(authContext);
        verify(elevationService, never()).resolve(any(), any());
        verify(sessionFactory, never()).setCurrentUser(any());
    }

    @Test
    public void appliesNothingWhenTheSessionHasNoElevation() throws Exception {
        runsBeforeTheSessionFilter();

        valve.invoke(authContext, valveContext);

        verify(sessionFactory, never()).setCurrentUser(notNull());
    }

    @Test
    public void stepsAsideWhenTheRequestCarriedItsOwnCredentials() throws Exception {
        runsBeforeTheSessionFilter();
        elevateAliceToRoot();
        when(authContext.isAuthRetrievedFromSession()).thenReturn(false);

        valve.invoke(authContext, valveContext);

        verify(elevationService, never()).resolve(any(), any());
        verify(sessionFactory, never()).setCurrentUser(notNull());
    }

    @Test
    public void stepsAsideForGuestAndForNoUser() throws Exception {
        runsBeforeTheSessionFilter();
        JahiaUser guest = user("guest");
        when(sessionFactory.getCurrentUser()).thenReturn(guest);
        valve.invoke(authContext, valveContext);

        when(sessionFactory.getCurrentUser()).thenReturn(null);
        valve.invoke(authContext, valveContext);

        verify(elevationService, never()).resolve(any(), any());
    }

    @Test
    public void anErrorMeansNoElevationAndNeverAFailedAuthentication() throws Exception {
        runsBeforeTheSessionFilter();
        when(elevationService.resolve(any(), any())).thenThrow(new IllegalStateException("boom"));

        valve.invoke(authContext, valveContext);

        verify(sessionFactory, never()).setCurrentUser(notNull());
    }

    // ------------------------------------------------------------ an identity left on the thread

    @Test
    public void clearsAnIdentityLeftOnTheThreadBeforeTheAccessCheckOfTheSystemTools() throws Exception {
        // That check reads the identity of the thread after the pipeline, and it clears nothing
        // first. A request that it refused earlier can have left a user there, or the target
        // account of an elevation: that identity must not count for this request.
        runsBeforeTheSessionFilter();

        valve.invoke(authContext, valveContext);

        InOrder order = inOrder(sessionFactory, valveContext);
        order.verify(sessionFactory).setCurrentUser(null);
        order.verify(valveContext).invokeNext(authContext);
    }

    @Test
    public void aRefusedRootHeaderLeavesNoUserForTheAccessCheckOfTheSystemTools() throws Exception {
        // The other valves do not run here, so nothing else would replace a leftover identity.
        runsBeforeTheSessionFilter();
        configure("rootLogin", "deny");
        when(request.getHeader("Authorization")).thenReturn(
                "Basic " + Base64.getEncoder().encodeToString("root:a-password".getBytes(StandardCharsets.UTF_8)));

        valve.invoke(authContext, valveContext);

        verify(sessionFactory).setCurrentUser(null);
        verify(valveContext, never()).invokeNext(any());
    }

    @Test
    public void leavesTheIdentityAloneInALaterRunOfThePipeline() throws Exception {
        // A caller that runs the pipeline after the session filter: the identity of the thread is
        // the one of this very request.
        when(request.getAttribute(AuthValveContext.class.getName())).thenReturn(mock(AuthValveContext.class));

        valve.invoke(authContext, valveContext);

        verify(sessionFactory, never()).setCurrentUser(null);
    }

    @Test
    public void clearsNothingWhileTheModuleIsSwitchedOff() throws Exception {
        runsBeforeTheSessionFilter();
        configure("enabled", "false");

        valve.invoke(authContext, valveContext);

        verify(valveContext).invokeNext(authContext);
        verify(sessionFactory, never()).setCurrentUser(any());
    }

    @Test
    public void passesOtherContextsThrough() throws Exception {
        Object other = new Object();

        valve.invoke(other, valveContext);

        verify(valveContext).invokeNext(other);
        verify(elevationService, never()).resolve(any(), any());
    }

    @Test
    public void doesNothingWhenThereIsNoRequest() throws Exception {
        when(authContext.getRequest()).thenReturn(null);

        valve.invoke(authContext, valveContext);

        verify(elevationService, never()).resolve(any(), any());
    }

    // ------------------------------------------------------------ direct root login

    @Test
    public void rootSignsInDirectlyUnlessTheOperatorDeniesIt() throws Exception {
        postLoginForm("root");
        when(sessionFactory.getCurrentUser()).thenReturn(root);

        valve.invoke(authContext, valveContext);

        verify(valveContext).invokeNext(authContext);
        verify(sessionFactory, never()).setCurrentUser(null);
    }

    @Test
    public void refusesALoginFormThatNamesRootBeforeThePasswordIsChecked() throws Exception {
        configure("rootLogin", "deny");
        postLoginForm("root");

        valve.invoke(authContext, valveContext);

        // No other valve runs: the password is never checked, so the answer says nothing about it.
        verify(valveContext, never()).invokeNext(any());
        // The login servlet then answers as it does for a wrong password.
        verify(request).setAttribute("login_valve_result", "unknown_user");
        verify(elevationService, never()).resolve(any(), any());
    }

    @Test
    public void refusesABasicHeaderThatNamesRootBeforeThePasswordIsChecked() throws Exception {
        configure("rootLogin", "deny");
        when(request.getHeader("Authorization")).thenReturn(
                "Basic " + Base64.getEncoder().encodeToString("root:a-password".getBytes(StandardCharsets.UTF_8)));

        valve.invoke(authContext, valveContext);

        verify(valveContext, never()).invokeNext(any());
        verify(request, never()).setAttribute(eq("login_valve_result"), any());
    }

    @Test
    public void aRefusedLoginAlsoEndsARootSessionOfTheRequest() throws Exception {
        configure("rootLogin", "deny");
        postLoginForm("root");
        HttpSession session = sessionOf(root);

        valve.invoke(authContext, valveContext);

        verify(session).invalidate();
    }

    @Test
    public void theLoginOfAnotherUserGoesOnWhenRootIsDenied() throws Exception {
        configure("rootLogin", "deny");
        postLoginForm("alice");

        valve.invoke(authContext, valveContext);

        verify(valveContext).invokeNext(authContext);
        verify(sessionFactory, never()).setCurrentUser(null);
    }

    @Test
    public void refusesRootHoweverTheRequestSignedIn() throws Exception {
        // A token, a cookie, single sign-on: whatever valve resolved root, root is refused.
        configure("rootLogin", "deny");
        when(authContext.isAuthRetrievedFromSession()).thenReturn(false);
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        HttpSession session = sessionOf(alice);

        valve.invoke(authContext, valveContext);

        verify(valveContext).invokeNext(authContext);
        verify(sessionFactory).setCurrentUser(null);
        verify(session, never()).invalidate();
        verify(elevationService, never()).resolve(any(), any());
    }

    @Test
    public void endsARootSessionThatStartedBeforeTheBlock() throws Exception {
        configure("rootLogin", "deny");
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        HttpSession session = sessionOf(root);

        valve.invoke(authContext, valveContext);

        verify(sessionFactory).setCurrentUser(null);
        verify(session).invalidate();
    }

    @Test
    public void answersTheAccessCheckOfTheSystemToolsWithTheLoginPageWhenItEndsARootSession() throws Exception {
        // The Shiro filter would store the refused request in the ended session, and fail.
        configure("rootLogin", "deny");
        runsBeforeTheSessionFilter();
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        HttpSession session = sessionOf(root);
        HttpServletResponse response = responseOfTheRequest();
        when(request.getContextPath()).thenReturn("/ctx");

        valve.invoke(authContext, valveContext);

        InOrder order = inOrder(session, response);
        order.verify(session).invalidate();
        order.verify(response).sendRedirect("/ctx/cms/login");
        verify(sessionFactory, times(2)).setCurrentUser(null); // the clean start, then the refusal
    }

    @Test
    public void answersARefusedRootLoginOfTheAccessCheckWithTheLoginPageWhenItEndsARootSession() throws Exception {
        configure("rootLogin", "deny");
        runsBeforeTheSessionFilter();
        postLoginForm("root");
        sessionOf(root);
        HttpServletResponse response = responseOfTheRequest();
        when(request.getContextPath()).thenReturn("");

        valve.invoke(authContext, valveContext);

        verify(response).sendRedirect("/cms/login");
    }

    @Test
    public void letsTheSessionFilterAnswerWhenItEndsARootSession() throws Exception {
        configure("rootLogin", "deny");
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        HttpSession session = sessionOf(root);
        HttpServletResponse response = responseOfTheRequest();

        valve.invoke(authContext, valveContext);

        verify(session).invalidate();
        verify(response, never()).sendRedirect(anyString());
    }

    @Test
    public void letsTheAccessCheckAnswerWhenNoSessionWasEnded() throws Exception {
        configure("rootLogin", "deny");
        runsBeforeTheSessionFilter();
        when(authContext.isAuthRetrievedFromSession()).thenReturn(false);
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        sessionOf(alice);
        HttpServletResponse response = responseOfTheRequest();

        valve.invoke(authContext, valveContext);

        verify(sessionFactory, times(2)).setCurrentUser(null); // the clean start, then the refusal
        verify(response, never()).sendRedirect(anyString());
    }

    @Test
    public void leavesACommittedResponseAlone() throws Exception {
        configure("rootLogin", "deny");
        runsBeforeTheSessionFilter();
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        sessionOf(root);
        HttpServletResponse response = responseOfTheRequest();
        when(response.isCommitted()).thenReturn(true);

        valve.invoke(authContext, valveContext);

        verify(response, never()).sendRedirect(anyString());
        verify(sessionFactory, times(2)).setCurrentUser(null); // the clean start, then the refusal
    }

    @Test
    public void refusesRootEvenWhenTheLoginPageCannotBeSent() throws Exception {
        configure("rootLogin", "deny");
        runsBeforeTheSessionFilter();
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        sessionOf(root);
        HttpServletResponse response = responseOfTheRequest();
        doThrow(new IOException("gone")).when(response).sendRedirect(anyString());

        valve.invoke(authContext, valveContext);

        verify(sessionFactory, times(2)).setCurrentUser(null); // the clean start, then the refusal
        verify(elevationService, never()).resolve(any(), any());
    }

    @Test
    public void refusesRootEvenWhenItsSessionCannotBeRead() throws Exception {
        configure("rootLogin", "deny");
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        when(request.getSession(false)).thenThrow(new IllegalArgumentException("boom"));

        valve.invoke(authContext, valveContext);

        verify(sessionFactory).setCurrentUser(null);
        verify(elevationService, never()).resolve(any(), any());
    }

    @Test
    public void turnsALoginThatSucceededAsRootIntoAFailedLogin() throws Exception {
        configure("rootLogin", "deny");
        when(authContext.isAuthRetrievedFromSession()).thenReturn(false);
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        when(request.getAttribute("login_valve_result")).thenReturn("ok");

        valve.invoke(authContext, valveContext);

        verify(request).setAttribute("login_valve_result", "unknown_user");
    }

    @Test
    public void neverCreatesASessionToRefuseRoot() throws Exception {
        configure("rootLogin", "deny");
        when(sessionFactory.getCurrentUser()).thenReturn(root);

        valve.invoke(authContext, valveContext);

        verify(request, never()).getSession();
        verify(request, never()).getSession(true);
        verify(authContext, never()).setInvalidateHttpSession(true);
    }

    @Test
    public void letsRootInFromAnAllowedAddress() throws Exception {
        configure("rootLogin", "deny", "rootLogin.allowedIps", "203.0.113.0/24");
        postLoginForm("root");
        when(sessionFactory.getCurrentUser()).thenReturn(root);

        valve.invoke(authContext, valveContext);

        verify(valveContext).invokeNext(authContext);
        verify(sessionFactory, never()).setCurrentUser(null);
    }

    @Test
    public void anElevationToRootStillWorksWhenRootIsDenied() throws Exception {
        // The point of the block: root is reached through an elevation, not directly.
        runsBeforeTheSessionFilter();
        configure("rootLogin", "deny");
        elevateAliceToRoot();

        valve.invoke(authContext, valveContext);

        // The last word is the target account: root is not refused here.
        InOrder order = inOrder(sessionFactory);
        order.verify(sessionFactory).setCurrentUser(null);
        order.verify(sessionFactory).setCurrentUser(root);
        order.verifyNoMoreInteractions();
    }

    @Test
    public void usesTheRealNameOfTheRootAccount() throws Exception {
        configure("rootLogin", "deny");
        when(userManager.getRootUserName()).thenReturn("superadmin");
        postLoginForm("superadmin");

        valve.invoke(authContext, valveContext);

        verify(valveContext, never()).invokeNext(any());
    }

    @Test
    public void whenTheCredentialsCannotBeReadTheResolvedUserIsStillChecked() throws Exception {
        configure("rootLogin", "deny");
        when(userManager.getRootUserName()).thenThrow(new IllegalStateException("repository not ready"));
        when(sessionFactory.getCurrentUser()).thenReturn(root);

        valve.invoke(authContext, valveContext);

        verify(valveContext).invokeNext(authContext);
        verify(sessionFactory).setCurrentUser(null);
    }

    @Test
    public void isTheSameValveAsAnotherOneWithItsIdentifier() {
        SudoAuthValve other = new SudoAuthValve();
        other.setElevationService(mock(ElevationService.class));
        valve.setId(SudoAuthValve.VALVE_ID);
        other.setId(SudoAuthValve.VALVE_ID);

        assertEquals(valve, other);
        assertEquals(valve.hashCode(), other.hashCode());
    }

    @Test
    public void isNotTheSameValveAsOneWithAnotherIdentifier() {
        SudoAuthValve other = new SudoAuthValve();
        valve.setId(SudoAuthValve.VALVE_ID);
        other.setId("anotherValve");

        assertNotEquals(valve, other);
    }
}
