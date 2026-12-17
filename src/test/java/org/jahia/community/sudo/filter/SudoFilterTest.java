package org.jahia.community.sudo.filter;

import org.jahia.api.Constants;
import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.elevation.ActiveElevation;
import org.jahia.community.sudo.elevation.Elevation;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.params.valves.AuthValveContext;
import org.jahia.services.content.JCRSessionFactory;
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
import java.util.Optional;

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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SudoFilterTest {

    private SudoFilter filter;
    private ElevationService elevationService;
    private JCRSessionFactory sessionFactory;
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

        filter = new SudoFilter();
        filter.setElevationService(elevationService);
        filter.setSessionFactory(sessionFactory);
    }

    private static JahiaUser user(String name, String path) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn(name);
        when(user.getName()).thenReturn(name);
        when(user.getLocalPath()).thenReturn(path);
        return user;
    }

    private void elevateAliceToRoot() {
        Elevation elevation = new Elevation("/users/alice", "/users/root", 1L, 2L, "admins", "password", "g");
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
    public void stripsLineBreaksFromNamesBeforeTheyReachTheLogs() throws Exception {
        JahiaUser odd = user("ali\r\nce", "/users/alice");
        when(sessionFactory.getCurrentUser()).thenReturn(odd);
        Elevation elevation = new Elevation("/users/alice", "/users/root", 1L, 2L, "admins", "password", "g");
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
}
