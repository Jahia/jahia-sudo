package org.jahia.community.sudo.filter;

import org.jahia.api.Constants;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class ShiroSessionFilterTest {

    /** The names that Shiro 1.x gives to the attributes of its login in the HTTP session. */
    private static final String PRINCIPALS = "org.apache.shiro.subject.support.DefaultSubjectContext_PRINCIPALS_SESSION_KEY";
    private static final String AUTHENTICATED = "org.apache.shiro.subject.support.DefaultSubjectContext_AUTHENTICATED_SESSION_KEY";

    private ShiroSessionFilter filter;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private FilterChain chain;
    private HttpSession session;

    @Before
    public void setUp() {
        filter = new ShiroSessionFilter();
        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
        chain = mock(FilterChain.class);
        session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
    }

    private void theSessionHoldsALoginOfShiro() {
        when(session.getAttribute(PRINCIPALS)).thenReturn(new Object());
        when(session.getAttribute(AUTHENTICATED)).thenReturn(Boolean.TRUE);
    }

    @Test
    public void runsBeforeTheShiroFilterOfTheCoreAndAfterTheFilterInFrontOfIt() {
        assertTrue("before the Shiro filter (order -3)", filter.getOrder() < -3f);
        assertTrue("after the core filter at order -4", filter.getOrder() > -4f);
        assertTrue(filter.isMatchAllUrls());
        assertEquals("the dispatch of the Shiro filter", Set.of("REQUEST"), filter.getDispatcherTypes());
    }

    @Test
    public void forgetsAStoredLoginBeforeTheShiroFilterReadsIt() throws Exception {
        theSessionHoldsALoginOfShiro();

        filter.doFilter(request, response, chain);

        InOrder order = inOrder(session, chain);
        order.verify(session).removeAttribute(PRINCIPALS);
        order.verify(session).removeAttribute(AUTHENTICATED);
        order.verify(chain).doFilter(request, response);
    }

    @Test
    public void forgetsTheLoginThatTheRequestStored() throws Exception {
        doAnswer(invocation -> {
            theSessionHoldsALoginOfShiro();
            return null;
        }).when(chain).doFilter(request, response);

        filter.doFilter(request, response, chain);

        InOrder order = inOrder(chain, session);
        order.verify(chain).doFilter(request, response);
        order.verify(session).removeAttribute(PRINCIPALS);
        order.verify(session).removeAttribute(AUTHENTICATED);
    }

    @Test
    public void forgetsThatLoginEvenWhenTheRequestFails() throws Exception {
        doAnswer(invocation -> {
            theSessionHoldsALoginOfShiro();
            throw new ServletException("boom");
        }).when(chain).doFilter(request, response);

        try {
            filter.doFilter(request, response, chain);
            fail("the failure of the request must reach the container");
        } catch (ServletException expected) {
            verify(session).removeAttribute(PRINCIPALS);
            verify(session).removeAttribute(AUTHENTICATED);
        }
    }

    @Test
    public void writesNothingToASessionWithoutALoginOfShiro() throws Exception {
        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(session, never()).removeAttribute(anyString());
    }

    @Test
    public void leavesTheUserOfJahiaInTheSession() throws Exception {
        theSessionHoldsALoginOfShiro();

        filter.doFilter(request, response, chain);

        verify(session, never()).removeAttribute(Constants.SESSION_USER);
    }

    @Test
    public void neverCreatesAnHttpSession() throws Exception {
        when(request.getSession(false)).thenReturn(null);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(request, never()).getSession();
        verify(request, never()).getSession(true);
    }

    @Test
    public void survivesASessionThatTheRequestEnded() throws Exception {
        doAnswer(invocation -> {
            when(session.getAttribute(anyString())).thenThrow(new IllegalStateException("invalidated"));
            return null;
        }).when(chain).doFilter(request, response);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    public void aFailureAfterTheRequestDoesNotHideItsOutcome() throws Exception {
        doAnswer(invocation -> {
            when(request.getSession(false)).thenThrow(new IllegalArgumentException("boom"));
            throw new ServletException("outcome");
        }).when(chain).doFilter(request, response);

        try {
            filter.doFilter(request, response, chain);
            fail("the failure of the request must reach the container");
        } catch (ServletException expected) {
            assertEquals("outcome", expected.getMessage());
        }
    }

    @Test
    public void doesNotRunTheRequestWhenAStoredLoginCannotBeForgotten() throws Exception {
        theSessionHoldsALoginOfShiro();
        doThrow(new IllegalArgumentException("boom")).when(session).removeAttribute(PRINCIPALS);

        try {
            filter.doFilter(request, response, chain);
            fail("a login that stays in the session would let the request skip the access check");
        } catch (IllegalArgumentException expected) {
            verifyNoInteractions(chain);
        }
    }

    @Test
    public void passesNonHttpRequestsThrough() throws Exception {
        ServletRequest plainRequest = mock(ServletRequest.class);
        ServletResponse plainResponse = mock(ServletResponse.class);

        filter.doFilter(plainRequest, plainResponse, chain);

        verify(chain).doFilter(plainRequest, plainResponse);
    }
}
