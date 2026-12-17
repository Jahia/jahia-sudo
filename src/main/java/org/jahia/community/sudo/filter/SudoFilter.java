package org.jahia.community.sudo.filter;

import org.jahia.api.Constants;
import org.jahia.bin.filters.AbstractServletFilter;
import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.elevation.ActiveElevation;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.params.valves.AuthValveContext;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.usermanager.JahiaUser;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Optional;
import java.util.Set;

/**
 * Runs the rest of a request as the target account of the elevation of its session.
 * <p>
 * It sits right after the core session filter, and that place is the point of the design. The core
 * filter resolves the user and, on the released versions of Jahia, writes that user into the HTTP
 * session. Switching the identity only after it means that the session always holds the real user:
 * an elevation can end, be revoked or be lost, and the session falls back to the real user by
 * itself.
 * <p>
 * A failure in this filter never blocks a request: the request goes on as the real user.
 */
@Component(service = AbstractServletFilter.class, immediate = true)
public class SudoFilter extends AbstractServletFilter {

    /** After the core session filter (-1) and before the URL rewriting (1). */
    static final float ORDER = -0.5f;

    private static final Logger LOGGER = LoggerFactory.getLogger(SudoFilter.class);

    private ElevationService elevationService;
    private JCRSessionFactory sessionFactory;

    public SudoFilter() {
        setFilterName("SudoFilter");
        setMatchAllUrls(true);
        setOrder(ORDER);
        // The same dispatches as the core session filter, which resets the user on each of them.
        setDispatcherTypes(Set.of("REQUEST", "ERROR"));
    }

    @Reference
    public void setElevationService(ElevationService elevationService) {
        this.elevationService = elevationService;
    }

    @Reference
    public void setSessionFactory(JCRSessionFactory sessionFactory) {
        this.sessionFactory = sessionFactory;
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
        JahiaUser sessionUser = null;
        Optional<ActiveElevation> elevation = Optional.empty();
        try {
            sessionUser = sessionAuthenticatedUser(request);
            if (sessionUser != null) {
                request.setAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER, sessionUser);
                elevation = elevationService.resolve(request, sessionUser);
            }
        } catch (RuntimeException e) {
            LOGGER.error("Cannot read the elevation of the session: the request goes on without it", e);
            elevation = Optional.empty();
        }
        if (sessionUser == null || elevation.isEmpty()) {
            chain.doFilter(servletRequest, servletResponse);
            return;
        }
        runAs(request, servletResponse, chain, sessionUser, elevation.get().getTargetUser());
    }

    /**
     * @return the user of the request if the core read it from the HTTP session, else null. A request
     *         that brought its own credentials (Basic, a token, a login form) is never elevated: its
     *         identity is the one it asked for.
     */
    private JahiaUser sessionAuthenticatedUser(HttpServletRequest request) {
        Object context = request.getAttribute(AuthValveContext.class.getName());
        if (!(context instanceof AuthValveContext) || !((AuthValveContext) context).isAuthRetrievedFromSession()) {
            return null;
        }
        JahiaUser user = sessionFactory.getCurrentUser();
        return user == null || JahiaUserManagerService.isGuest(user) ? null : user;
    }

    private void runAs(HttpServletRequest request, ServletResponse response, FilterChain chain, JahiaUser realUser,
            JahiaUser targetUser) throws IOException, ServletException {
        String realName = SudoAudit.clean(realUser.getUsername());
        String targetName = SudoAudit.clean(targetUser.getUsername());
        request.setAttribute(SudoConstants.REQUEST_ATTR_REAL_USER, realName);
        request.setAttribute(SudoConstants.REQUEST_ATTR_TARGET_USER, targetName);
        SudoAudit.LOG.info("sudo: REQUEST user={} target={} method={} uri={} ip={}", realName, targetName,
                SudoAudit.clean(request.getMethod()), SudoAudit.clean(request.getRequestURI()),
                SudoAudit.clean(request.getRemoteAddr()));
        sessionFactory.setCurrentUser(targetUser);
        MDC.put(SudoConstants.MDC_KEY, realName + " as " + targetName);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(SudoConstants.MDC_KEY);
            sessionFactory.setCurrentUser(realUser);
            guardSession(request, realUser, targetUser);
        }
    }

    /**
     * Checks that the elevated request did not store the target account in the HTTP session. The
     * core does not do it, but code that copies "the current user" into the session would turn a
     * timed elevation into a full session of the target account. Such a session is ended.
     */
    private void guardSession(HttpServletRequest request, JahiaUser realUser, JahiaUser targetUser) {
        try {
            HttpSession session = request.getSession(false);
            Object stored = session == null ? null : session.getAttribute(Constants.SESSION_USER);
            if (!(stored instanceof JahiaUser)) {
                return;
            }
            String storedPath = ((JahiaUser) stored).getLocalPath();
            if (storedPath != null && storedPath.equals(targetUser.getLocalPath())
                    && !storedPath.equals(realUser.getLocalPath())) {
                SudoAudit.LOG.error("sudo: SESSION_INVALIDATED an elevated request of {} stored {} in the session",
                        SudoAudit.clean(realUser.getLocalPath()), SudoAudit.clean(storedPath));
                session.invalidate();
            }
        } catch (IllegalStateException e) {
            LOGGER.debug("The session ended during the elevated request: nothing to check", e);
        }
    }
}
