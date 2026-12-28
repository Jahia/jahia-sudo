package org.jahia.community.sudo.filter;

import org.jahia.api.Constants;
import org.jahia.community.sudo.audit.PostedEvents;
import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.elevation.ActiveElevation;
import org.jahia.community.sudo.elevation.Elevation;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.params.valves.AuthValveContext;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.securityfilter.PermissionService;
import org.jahia.services.securityfilter.ScopeDefinition;
import org.jahia.services.usermanager.JahiaUser;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;
import org.slf4j.MDC;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class SudoFilterTest {

    private SudoFilter filter;
    private ElevationService elevationService;
    private JCRSessionFactory sessionFactory;
    private PermissionService permissionService;
    private Set<ScopeDefinition> scopesOfAlice;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private FilterChain chain;
    private AuthValveContext authContext;
    private JahiaUser alice;
    private JahiaUser root;

    @Before
    public void setUp() {
        elevationService = mock(ElevationService.class);
        sessionFactory = mock(JCRSessionFactory.class);
        permissionService = mock(PermissionService.class);
        scopesOfAlice = Set.of(mock(ScopeDefinition.class));
        when(permissionService.getCurrentScopes()).thenReturn(scopesOfAlice);
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
        chain = mock(FilterChain.class);
        authContext = mock(AuthValveContext.class);
        alice = user("alice", "/users/alice");
        root = user("root", "/users/root");

        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/modules/graphql");
        when(request.getAttribute(AuthValveContext.class.getName())).thenReturn(authContext);
        when(authContext.isAuthRetrievedFromSession()).thenReturn(true);
        when(sessionFactory.getCurrentUser()).thenReturn(alice);
        when(elevationService.resolve(any(), any())).thenReturn(Optional.empty());
        when(root.isRoot()).thenReturn(true);
        when(request.getRemoteAddr()).thenReturn("203.0.113.7");
        configure();

        filter = new SudoFilter();
        filter.setElevationService(elevationService);
        filter.setSessionFactory(sessionFactory);
        filter.setPermissionService(permissionService);
    }

    private static JahiaUser user(String name, String path) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn(name);
        when(user.getName()).thenReturn(name);
        when(user.getLocalPath()).thenReturn(path);
        return user;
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

    /** A request of a visitor during which some code signs root in and stores it in the session. */
    private HttpSession aLoginInsideTheRequestStoresRootInTheSession() {
        when(authContext.isAuthRetrievedFromSession()).thenReturn(false);
        when(sessionFactory.getCurrentUser()).thenReturn(null);
        HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(Constants.SESSION_USER)).thenReturn(root);
        when(request.getSession(false)).thenReturn(session);
        return session;
    }

    private void elevateAliceToRoot() {
        Elevation elevation = new Elevation("/users/alice", "/users/root", 1L, 2L, "admins", "password",
                new Elevation.Stamp("g", 0L));
        when(elevationService.resolve(request, alice)).thenReturn(Optional.of(new ActiveElevation(elevation, root)));
    }

    @Test
    public void runsAfterTheCoreSessionFilterAndBeforeTheRestOfTheChain() {
        assertTrue("after JcrSessionFilter (order -1)", filter.getOrder() > -1f);
        assertTrue("before UrlRewriteFilter (order 1)", filter.getOrder() < 1f);
        assertTrue(filter.isMatchAllUrls());
        assertTrue(filter.getDispatcherTypes().contains("REQUEST"));
        assertTrue(filter.getDispatcherTypes().contains("ERROR"));
    }

    @Test
    public void leavesARequestWithoutElevationAsItIs() throws Exception {
        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(sessionFactory, never()).setCurrentUser(any());
        verify(request, never()).setAttribute(eq(SudoConstants.REQUEST_ATTR_TARGET_USER), any());
    }

    @Test
    public void recordsTheSessionUserOnTheRequestForTheElevationApi() throws Exception {
        filter.doFilter(request, response, chain);

        verify(request).setAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER, alice);
    }

    @Test
    public void runsTheRestOfTheRequestAsTheTargetUser() throws Exception {
        elevateAliceToRoot();

        filter.doFilter(request, response, chain);

        InOrder order = inOrder(sessionFactory, chain);
        order.verify(sessionFactory).setCurrentUser(root);
        order.verify(chain).doFilter(request, response);
        order.verify(sessionFactory).setCurrentUser(alice);
        verify(request).setAttribute(SudoConstants.REQUEST_ATTR_REAL_USER, "alice");
        verify(request).setAttribute(SudoConstants.REQUEST_ATTR_TARGET_USER, "root");
    }

    @Test
    public void theRequestLineHoldsTheRawUriAndThePathThatTheContainerMaps() throws Exception {
        elevateAliceToRoot();
        when(request.getRequestURI()).thenReturn("/a/../a/../modules/graphql");
        when(request.getServletPath()).thenReturn("/modules");
        when(request.getPathInfo()).thenReturn("/graphql");
        AuditTrail trail = AuditTrail.open();
        try {
            filter.doFilter(request, response, chain);
        } finally {
            trail.close();
        }

        assertEquals(java.util.List.of("INFO sudo: REQUEST user=alice target=root method=POST "
                + "uri=/a/../a/../modules/graphql mapped-path=/modules/graphql ip=203.0.113.7"), trail.lines());
    }

    @Test
    public void theRequestLineHoldsTheServletPathAloneWhenThereIsNoPathInfo() throws Exception {
        elevateAliceToRoot();
        when(request.getServletPath()).thenReturn("/modules/graphql");
        when(request.getPathInfo()).thenReturn(null);
        AuditTrail trail = AuditTrail.open();
        try {
            filter.doFilter(request, response, chain);
        } finally {
            trail.close();
        }

        assertTrue(trail.lines().toString(), trail.lines().get(0).contains(" mapped-path=/modules/graphql ip="));
    }

    private static final String FORGED_URI = "/a b key=value";

    @Test
    public void theRequestLineHoldsOneFieldOfEachKeyWhateverTheUriHolds() throws Exception {
        elevateAliceToRoot();
        when(request.getRequestURI()).thenReturn(FORGED_URI);
        when(request.getServletPath()).thenReturn("/x y key=value");
        AuditTrail trail = AuditTrail.open();
        try {
            filter.doFilter(request, response, chain);
        } finally {
            trail.close();
        }

        assertEquals(java.util.List.of("user", "target", "method", "uri", "mapped-path", "ip"),
                AuditTrail.fieldKeys(trail.lines().get(0)));
    }

    @Test
    public void theWebSocketLineHoldsTheMappedPathAndOneFieldOfEachKey() throws Exception {
        elevateAliceToRoot();
        theRequestHasUpgradeHeaders("websocket");
        when(request.getRequestURI()).thenReturn(FORGED_URI);
        when(request.getServletPath()).thenReturn("/ws");
        when(request.getPathInfo()).thenReturn("/room key=value");
        AuditTrail trail = AuditTrail.open();
        try {
            filter.doFilter(request, response, chain);
        } finally {
            trail.close();
        }

        assertEquals(java.util.List.of("INFO sudo: WEBSOCKET_NOT_ELEVATED user=alice target=root method=POST "
                + "uri=\"/a b key=value\" mapped-path=\"/ws/room key=value\" ip=203.0.113.7"), trail.lines());
        assertEquals(java.util.List.of("user", "target", "method", "uri", "mapped-path", "ip"),
                AuditTrail.fieldKeys(trail.lines().get(0)));
    }

    @Test
    public void theRootRefusalLineHoldsThePathAndOneFieldOfEachKeyWhateverTheClientWrites() throws Exception {
        configure("rootLogin", "deny", "rootLogin.clientIpHeader", "X-Client");
        aLoginInsideTheRequestStoresRootInTheSession();
        when(request.getHeaders("X-Client")).thenAnswer(call -> Collections.enumeration(
                java.util.List.of("203.0.113.9 key=value")));
        when(request.getRequestURI()).thenReturn(FORGED_URI);
        when(request.getServletPath()).thenReturn("/cms");
        when(request.getPathInfo()).thenReturn("/render key=value");
        AuditTrail trail = AuditTrail.open();
        try {
            filter.doFilter(request, response, chain);
        } finally {
            trail.close();
        }

        String line = trail.lines().get(0);
        assertTrue(line, line.contains("ROOT_LOGIN_REFUSED"));
        assertTrue(line, line.contains("address=\"203.0.113.9 key=value\""));
        assertTrue(line, line.contains("mapped-path=\"/cms/render key=value\""));
        assertEquals(java.util.List.of("via", "address", "remote", "method", "uri", "mapped-path"), AuditTrail.fieldKeys(line));
    }

    @Test
    public void givesTheElevatedRequestTheApiScopesOfTheTargetUser() throws Exception {
        // Jahia chooses the API scopes of a request before this filter, for the real user. A user
        // who is not privileged would keep a closed GraphQL API during an elevation to root.
        elevateAliceToRoot();

        filter.doFilter(request, response, chain);

        InOrder order = inOrder(sessionFactory, permissionService, chain);
        order.verify(sessionFactory).setCurrentUser(root);
        order.verify(permissionService).resetScopes();
        order.verify(permissionService).initScopes(request);
        order.verify(chain).doFilter(request, response);
        order.verify(sessionFactory).setCurrentUser(alice);
        order.verify(permissionService).setCurrentScopes(scopesOfAlice);
    }

    @Test
    public void leavesTheApiScopesAloneWithoutElevation() throws Exception {
        filter.doFilter(request, response, chain);

        verifyNoInteractions(permissionService);
    }

    @Test
    public void putsTheApiScopesOfTheRealUserBackWhenTheChainFails() throws Exception {
        elevateAliceToRoot();
        doThrow(new ServletException("downstream")).when(chain).doFilter(request, response);

        try {
            filter.doFilter(request, response, chain);
            fail("the exception of the chain must not be swallowed");
        } catch (ServletException expected) {
            verify(permissionService).setCurrentScopes(scopesOfAlice);
        }
    }

    @Test
    public void leavesNoApiScopeBehindWhenTheRequestHadNoneBefore() throws Exception {
        when(permissionService.getCurrentScopes()).thenReturn(null);
        elevateAliceToRoot();

        filter.doFilter(request, response, chain);

        // Once before the scopes of the target account, once after the request.
        verify(permissionService, times(2)).resetScopes();
        verify(permissionService, never()).setCurrentScopes(any());
    }

    @Test
    public void doesNotRunTheRequestWhenTheApiScopesCannotBeChosen() throws Exception {
        elevateAliceToRoot();
        doThrow(new IllegalStateException("boom")).when(permissionService).initScopes(request);

        try {
            filter.doFilter(request, response, chain);
            fail("a request must not go on with the identity of one user and the scopes of another");
        } catch (IllegalStateException expected) {
            verify(chain, never()).doFilter(any(), any());
            verify(sessionFactory).setCurrentUser(alice);
            verify(permissionService).setCurrentScopes(scopesOfAlice);
            assertNull(MDC.get(SudoConstants.MDC_KEY));
        }
    }

    @Test
    public void closesTheApiWhenTheScopesOfTheRealUserCannotBePutBack() throws Exception {
        // For Jahia, a thread without a set of scopes passes every API check, and an empty set
        // passes none. Neither the scopes of the target account nor "no set" may stay.
        elevateAliceToRoot();
        doThrow(new IllegalStateException("boom")).when(permissionService).setCurrentScopes(scopesOfAlice);

        filter.doFilter(request, response, chain);

        verify(sessionFactory).setCurrentUser(alice);
        verify(permissionService).setCurrentScopes(Collections.emptySet());
        // The only reset is the one that comes before the scopes of the target account.
        verify(permissionService, times(1)).resetScopes();
        assertNull(MDC.get(SudoConstants.MDC_KEY));
    }

    @Test
    public void restoresTheRealUserEvenWhenTheApiCannotBeClosed() throws Exception {
        elevateAliceToRoot();
        doThrow(new IllegalStateException("boom")).when(permissionService).setCurrentScopes(any());

        filter.doFilter(request, response, chain);

        verify(sessionFactory).setCurrentUser(alice);
        assertNull(MDC.get(SudoConstants.MDC_KEY));
    }

    @Test
    public void marksTheLogContextDuringTheElevatedRequestOnly() throws Exception {
        elevateAliceToRoot();
        final String[] seen = new String[1];
        doAnswer(i -> {
            seen[0] = MDC.get(SudoConstants.MDC_KEY);
            return null;
        }).when(chain).doFilter(request, response);

        filter.doFilter(request, response, chain);

        assertEquals("alice as root", seen[0]);
        assertNull(MDC.get(SudoConstants.MDC_KEY));
    }

    @Test
    public void neverCreatesAnHttpSession() throws Exception {
        elevateAliceToRoot();

        filter.doFilter(request, response, chain);

        verify(request, never()).getSession();
        verify(request, never()).getSession(true);
    }

    @Test
    public void endsASessionInWhichTheElevatedRequestStoredTheTargetUser() throws Exception {
        // Code that copies "the current user" into the session would turn a timed elevation into
        // a full session of the target account.
        elevateAliceToRoot();
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(Constants.SESSION_USER)).thenReturn(root);

        filter.doFilter(request, response, chain);

        verify(session).invalidate();
    }

    @Test
    public void postsTheEndOfASessionThatHoldsTheTargetUser() throws Exception {
        PostedEvents posted = new PostedEvents();
        filter.setSecurityEvents(posted.on(System::currentTimeMillis));
        elevateAliceToRoot();
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(Constants.SESSION_USER)).thenReturn(root);

        filter.doFilter(request, response, chain);

        assertEquals(java.util.List.of("SUDO_SESSION_INVALIDATED"), posted.types());
        assertEquals("alice", posted.last().get("actor"));
        assertEquals("root", posted.last().get("target"));
    }

    @Test
    public void postsTheRefusalOfRootThatSignedInDuringTheRequest() throws Exception {
        PostedEvents posted = new PostedEvents();
        filter.setSecurityEvents(posted.on(System::currentTimeMillis));
        configure("rootLogin", "deny");
        aLoginInsideTheRequestStoresRootInTheSession();

        filter.doFilter(request, response, chain);

        assertEquals(java.util.List.of("ROOT_LOGIN_REFUSED"), posted.types());
        assertEquals("request", posted.last().get("via"));
        assertEquals("203.0.113.7", posted.last().get("sourceIp"));
    }

    @Test
    public void leavesASessionThatStillHoldsTheRealUser() throws Exception {
        elevateAliceToRoot();
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(Constants.SESSION_USER)).thenReturn(alice);

        filter.doFilter(request, response, chain);

        verify(session, never()).invalidate();
    }

    @Test
    public void survivesASessionThatTheElevatedRequestEnded() throws Exception {
        elevateAliceToRoot();
        when(request.getSession(false)).thenThrow(new IllegalStateException("invalidated"));

        filter.doFilter(request, response, chain);

        verify(sessionFactory).setCurrentUser(alice);
    }

    @Test
    public void stepsAsideWhenTheRequestCarriedItsOwnCredentials() throws Exception {
        when(authContext.isAuthRetrievedFromSession()).thenReturn(false);

        filter.doFilter(request, response, chain);

        verify(elevationService, never()).resolve(any(), any());
        verify(request, never()).setAttribute(eq(SudoConstants.REQUEST_ATTR_SESSION_USER), any());
        verify(sessionFactory, never()).setCurrentUser(any());
        verify(chain).doFilter(request, response);
    }

    @Test
    public void stepsAsideWhenTheCorePipelineDidNotRun() throws Exception {
        when(request.getAttribute(AuthValveContext.class.getName())).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(elevationService, never()).resolve(any(), any());
        verify(chain).doFilter(request, response);
    }

    @Test
    public void stepsAsideForGuest() throws Exception {
        JahiaUser guest = user("guest", "/users/guest");
        when(sessionFactory.getCurrentUser()).thenReturn(guest);

        filter.doFilter(request, response, chain);

        verify(elevationService, never()).resolve(any(), any());
        verify(chain).doFilter(request, response);
    }

    @Test
    public void stepsAsideWhenNoUserIsBound() throws Exception {
        when(sessionFactory.getCurrentUser()).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(elevationService, never()).resolve(any(), any());
        verify(chain).doFilter(request, response);
    }

    @Test
    public void anErrorWhileResolvingMeansNoElevationAndNeverNoAccess() throws Exception {
        when(elevationService.resolve(any(), any())).thenThrow(new IllegalStateException("boom"));

        filter.doFilter(request, response, chain);

        verify(sessionFactory, never()).setCurrentUser(any());
        verify(chain).doFilter(request, response);
    }

    @Test
    public void restoresTheRealUserAndLetsTheExceptionThroughWhenTheChainFails() throws Exception {
        elevateAliceToRoot();
        doThrow(new ServletException("downstream")).when(chain).doFilter(request, response);

        try {
            filter.doFilter(request, response, chain);
            fail("the exception of the chain must not be swallowed");
        } catch (ServletException expected) {
            assertEquals("downstream", expected.getMessage());
        }

        verify(sessionFactory).setCurrentUser(alice);
        assertNull(MDC.get(SudoConstants.MDC_KEY));
    }

    @Test
    public void restoresTheRealUserEvenWhenTheSessionCannotBeChecked() throws Exception {
        elevateAliceToRoot();
        when(request.getSession(false)).thenThrow(new IllegalArgumentException("boom"));

        filter.doFilter(request, response, chain);

        InOrder order = inOrder(sessionFactory, chain);
        order.verify(sessionFactory).setCurrentUser(root);
        order.verify(chain).doFilter(request, response);
        order.verify(sessionFactory).setCurrentUser(alice);
        assertNull(MDC.get(SudoConstants.MDC_KEY));
    }

    @Test
    public void restoresTheRealUserWhenTheSwitchItselfFails() throws Exception {
        elevateAliceToRoot();
        doThrow(new IllegalStateException("boom")).when(sessionFactory).setCurrentUser(root);

        try {
            filter.doFilter(request, response, chain);
            fail("a request must not go on when its identity is unknown");
        } catch (IllegalStateException expected) {
            verify(sessionFactory).setCurrentUser(alice);
            verify(chain, never()).doFilter(any(), any());
            assertNull(MDC.get(SudoConstants.MDC_KEY));
        }
    }

    @Test
    public void stripsLineBreaksFromNamesBeforeTheyReachTheLogs() throws Exception {
        JahiaUser odd = user("ali\r\nce", "/users/alice");
        when(sessionFactory.getCurrentUser()).thenReturn(odd);
        Elevation elevation = new Elevation("/users/alice", "/users/root", 1L, 2L, "admins", "password",
                new Elevation.Stamp("g", 0L));
        when(elevationService.resolve(request, odd)).thenReturn(Optional.of(new ActiveElevation(elevation, root)));
        final String[] seen = new String[1];
        doAnswer(i -> {
            seen[0] = MDC.get(SudoConstants.MDC_KEY);
            return null;
        }).when(chain).doFilter(request, response);

        filter.doFilter(request, response, chain);

        assertEquals("ali__ce as root", seen[0]);
    }

    @Test
    public void passesNonHttpRequestsThrough() throws IOException, ServletException {
        ServletRequest plainRequest = mock(ServletRequest.class);
        ServletResponse plainResponse = mock(ServletResponse.class);

        filter.doFilter(plainRequest, plainResponse, chain);

        verify(chain).doFilter(plainRequest, plainResponse);
        verify(plainRequest, never()).setAttribute(anyString(), any());
    }

    // ------------------------------------------------------------ direct root login

    @Test
    public void endsARootSessionThatALoginInsideTheRequestCreated() throws Exception {
        // A login made by code that runs inside the request does not go through the pipeline.
        configure("rootLogin", "deny");
        HttpSession session = aLoginInsideTheRequestStoresRootInTheSession();

        filter.doFilter(request, response, chain);

        InOrder order = inOrder(chain, session);
        order.verify(chain).doFilter(request, response);
        order.verify(session).invalidate();
    }

    @Test
    public void endsThatSessionEvenWhenTheRequestFails() throws Exception {
        configure("rootLogin", "deny");
        HttpSession session = aLoginInsideTheRequestStoresRootInTheSession();
        doThrow(new ServletException("boom")).when(chain).doFilter(request, response);

        try {
            filter.doFilter(request, response, chain);
            fail("the failure of the request must reach the container");
        } catch (ServletException expected) {
            verify(session).invalidate();
        }
    }

    @Test
    public void leavesARootSessionAloneWhenRootMaySignIn() throws Exception {
        HttpSession session = aLoginInsideTheRequestStoresRootInTheSession();

        filter.doFilter(request, response, chain);

        verify(session, never()).invalidate();
    }

    @Test
    public void leavesARootSessionAloneFromAnAllowedAddress() throws Exception {
        configure("rootLogin", "deny", "rootLogin.allowedIps", "203.0.113.7");
        HttpSession session = aLoginInsideTheRequestStoresRootInTheSession();

        filter.doFilter(request, response, chain);

        verify(session, never()).invalidate();
    }

    @Test
    public void anElevationToRootIsNotARootSession() throws Exception {
        configure("rootLogin", "deny");
        elevateAliceToRoot();
        HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(Constants.SESSION_USER)).thenReturn(alice);
        when(request.getSession(false)).thenReturn(session);

        filter.doFilter(request, response, chain);

        verify(sessionFactory).setCurrentUser(root);
        verify(session, never()).invalidate();
    }

    @Test
    public void theRootCheckNeverCreatesASessionAndNeverFailsARequest() throws Exception {
        configure("rootLogin", "deny");
        when(request.getSession(false)).thenThrow(new IllegalArgumentException("boom"));

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(request, never()).getSession();
        verify(request, never()).getSession(true);
    }

    // ------------------------------------------------------------ root that the valve did not see

    /** The core resolved root for the request: a valve in front of the module valve did it. */
    private HttpSession rootReachedTheFilter() {
        when(sessionFactory.getCurrentUser()).thenReturn(root);
        HttpSession session = mock(HttpSession.class);
        when(session.getAttribute(Constants.SESSION_USER)).thenReturn(root);
        // As in the container: a session that was ended refuses to be read.
        doAnswer(invocation -> {
            when(session.getAttribute(anyString())).thenThrow(new IllegalStateException("invalidated"));
            return null;
        }).when(session).invalidate();
        when(request.getSession(false)).thenReturn(session);
        return session;
    }

    @Test
    public void refusesARootThatTheValveOfTheModuleDidNotSee() throws Exception {
        configure("rootLogin", "deny");
        HttpSession session = rootReachedTheFilter();

        filter.doFilter(request, response, chain);

        verifyNoInteractions(chain);
        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(session).invalidate();
        verify(sessionFactory).setCurrentUser(null);
    }

    @Test
    public void refusesThatRootWithoutASessionToo() throws Exception {
        configure("rootLogin", "deny");
        rootReachedTheFilter();
        when(request.getSession(false)).thenReturn(null);

        filter.doFilter(request, response, chain);

        verifyNoInteractions(chain);
        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(request, never()).getSession(true);
    }

    @Test
    public void doesNotTouchAResponseThatIsAlreadyCommitted() throws Exception {
        configure("rootLogin", "deny");
        rootReachedTheFilter();
        when(response.isCommitted()).thenReturn(true);

        filter.doFilter(request, response, chain);

        verifyNoInteractions(chain);
        verify(response, never()).setStatus(HttpServletResponse.SC_FORBIDDEN);
    }

    @Test
    public void letsRootThroughWhenRootMaySignIn() throws Exception {
        HttpSession session = rootReachedTheFilter();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(session, never()).invalidate();
    }

    @Test
    public void letsRootThroughFromAnAllowedAddress() throws Exception {
        configure("rootLogin", "deny", "rootLogin.allowedIps", "203.0.113.7");
        HttpSession session = rootReachedTheFilter();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(session, never()).invalidate();
    }

    @Test
    public void aFailureOfTheRootCheckBeforeTheRequestLetsItRun() throws Exception {
        rootReachedTheFilter();
        when(elevationService.getSettings()).thenThrow(new IllegalStateException("boom"));

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    /** The request carries one header line "Upgrade" for each given value. */
    private void theRequestHasUpgradeHeaders(String... lines) {
        when(request.getHeaders("Upgrade")).thenReturn(Collections.enumeration(Arrays.asList(lines)));
    }

    private void assertTheRequestRanAsAlice() throws Exception {
        verify(chain).doFilter(request, response);
        verify(sessionFactory, never()).setCurrentUser(any());
        verify(permissionService, never()).initScopes(any());
        verify(request, never()).setAttribute(eq(SudoConstants.REQUEST_ATTR_TARGET_USER), any());
    }

    private void assertTheRequestRanAsRoot() throws Exception {
        InOrder order = inOrder(sessionFactory, chain);
        order.verify(sessionFactory).setCurrentUser(root);
        order.verify(chain).doFilter(request, response);
    }

    @Test
    public void neverElevatesAWebSocketHandshake() throws Exception {
        elevateAliceToRoot();
        theRequestHasUpgradeHeaders("websocket");

        filter.doFilter(request, response, chain);

        assertTheRequestRanAsAlice();
    }

    @Test
    public void readsTheUpgradeHeaderWithoutCaseAsAListOfTokensAndOnEveryLine() throws Exception {
        String[][] headers = {{"WebSocket"}, {"h2c , WEBSOCKET"}, {"h2c", "websocket"}};
        for (String[] lines : headers) {
            setUp();
            elevateAliceToRoot();
            theRequestHasUpgradeHeaders(lines);

            filter.doFilter(request, response, chain);

            assertTheRequestRanAsAlice();
        }
    }

    @Test
    public void stillElevatesARequestThatUpgradesToAnotherProtocol() throws Exception {
        elevateAliceToRoot();
        theRequestHasUpgradeHeaders("h2c");

        filter.doFilter(request, response, chain);

        assertTheRequestRanAsRoot();
    }

    @Test
    public void stillElevatesARequestWhoseUpgradeValueOnlyContainsTheWord() throws Exception {
        elevateAliceToRoot();
        theRequestHasUpgradeHeaders("websockets, x-websocket");

        filter.doFilter(request, response, chain);

        assertTheRequestRanAsRoot();
    }

    @Test
    public void stillElevatesARequestWhenTheHeadersCannotBeRead() throws Exception {
        elevateAliceToRoot();
        when(request.getHeaders("Upgrade")).thenReturn(null);

        filter.doFilter(request, response, chain);

        assertTheRequestRanAsRoot();
    }

    @Test
    public void aWebSocketHandshakeWithoutElevationRunsAsItIs() throws Exception {
        theRequestHasUpgradeHeaders("websocket");

        filter.doFilter(request, response, chain);

        assertTheRequestRanAsAlice();
    }

    @Test
    public void theRootRulesStillApplyToAWebSocketHandshake() throws Exception {
        configure("rootLogin", "deny");
        rootReachedTheFilter();
        theRequestHasUpgradeHeaders("websocket");

        filter.doFilter(request, response, chain);

        verifyNoInteractions(chain);
        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
    }

    @Test
    public void aFailureToReadTheElevationOfAWebSocketHandshakeLetsItRunAsTheRealUser() throws Exception {
        theRequestHasUpgradeHeaders("websocket");
        when(elevationService.resolve(any(), any())).thenThrow(new IllegalStateException("boom"));

        filter.doFilter(request, response, chain);

        assertTheRequestRanAsAlice();
    }
}
