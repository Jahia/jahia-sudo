package org.jahia.community.sudo.filter;

import org.jahia.bin.filters.AbstractServletFilter;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.util.List;
import java.util.Set;

/**
 * Keeps the login of the access check of the system tools out of the HTTP session.
 * <p>
 * The core guards the system tools with a Shiro filter (order -3). When that filter knows no user,
 * it runs the authentication pipeline, so the valve of this module, and signs in the user that the
 * pipeline gives. Up to Jahia 8.2.3.7, Shiro then stores that login in the HTTP session and trusts
 * it on the next requests without running the pipeline again. During an elevation that login is
 * the target account, and it would outlive the elevation. A session of root would also pass the
 * check from an address that the block of root refuses.
 * <p>
 * This filter runs right before the Shiro filter and removes the two attributes of that login,
 * before and after each request. Shiro then asks the pipeline on every guarded request, as it does
 * from Jahia 8.2.3.8, where the core keeps the login out of the session. There the attributes are
 * never written, and this filter finds nothing to remove.
 */
@Component(service = AbstractServletFilter.class, immediate = true)
public class ShiroSessionFilter extends AbstractServletFilter {

    /** After the core filter at order -4 and before the Shiro filter of the core (-3). */
    static final float ORDER = -3.5f;

    /** The prefix of the names of the attributes that Shiro 1.x writes into the HTTP session. */
    private static final String SHIRO_SUBJECT_CONTEXT = "org.apache.shiro.subject.support.DefaultSubjectContext";
    private static final List<String> LOGIN_ATTRIBUTES = List.of(
            SHIRO_SUBJECT_CONTEXT + "_PRINCIPALS_SESSION_KEY",
            SHIRO_SUBJECT_CONTEXT + "_AUTHENTICATED_SESSION_KEY");

    private static final Logger LOGGER = LoggerFactory.getLogger(ShiroSessionFilter.class);

    public ShiroSessionFilter() {
        setFilterName("SudoShiroSessionFilter");
        setMatchAllUrls(true);
        setOrder(ORDER);
        // The dispatch of the Shiro filter of the core.
        setDispatcherTypes(Set.of("REQUEST"));
    }

    @Override
    public void init(FilterConfig filterConfig) {
        // nothing to initialize
    }

    @Override
    public void destroy() {
        // nothing to release
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {
        if (!(servletRequest instanceof HttpServletRequest)) {
            chain.doFilter(servletRequest, servletResponse);
            return;
        }
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        // An error here ends the request: a login that stays in the session skips the access check.
        forgetStoredLogin(request);
        try {
            chain.doFilter(request, servletResponse);
        } finally {
            forgetStoredLoginAfterTheRequest(request);
        }
    }

    /** Removes the login that this request stored, so that no other request of the session finds it. */
    private static void forgetStoredLoginAfterTheRequest(HttpServletRequest request) {
        try {
            forgetStoredLogin(request);
        } catch (RuntimeException e) {
            // Not thrown further: it would hide the outcome of the request. The next request of
            // the session removes the login before the access check.
            LOGGER.error("Cannot remove the login of the access check from the session", e);
        }
    }

    /** Never creates a session, and writes to a session only to remove an attribute it holds. */
    private static void forgetStoredLogin(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return;
        }
        try {
            for (String attribute : LOGIN_ATTRIBUTES) {
                if (session.getAttribute(attribute) != null) {
                    session.removeAttribute(attribute);
                }
            }
        } catch (IllegalStateException e) {
            LOGGER.debug("The session ended: no login to remove", e);
        }
    }
}
