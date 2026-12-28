package org.jahia.community.sudo.filter;

import org.jahia.api.Constants;
import org.jahia.bin.filters.AbstractServletFilter;
import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.audit.RequestPaths;
import org.jahia.community.sudo.audit.SecurityEvents;
import org.jahia.community.sudo.audit.SecurityEvents.Account;
import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.elevation.ActiveElevation;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.community.sudo.rootlogin.RootLoginGate;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;
import org.jahia.params.valves.AuthValveContext;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.securityfilter.PermissionService;
import org.jahia.services.securityfilter.ScopeDefinition;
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
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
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
 * A failure to read the elevation never blocks a request: the request goes on as the real user.
 * <p>
 * The API security of Jahia chooses the scopes of a request in a filter that runs before this one,
 * so it chooses them for the real user. This filter chooses them again for the target account.
 * Otherwise a user who is not privileged would run as root and still get the answer
 * "Permission denied" from the GraphQL API.
 * <p>
 * It also completes the block of the direct root login. The valve of this module refuses root in
 * the authentication pipeline, but code that runs inside a request can sign a user in without the
 * pipeline (a login mutation, for example). When root is denied, a request that ends with root in
 * its HTTP session loses that session, so that such a login never gives a session of root. It
 * cannot undo what the rest of that one request did as root: see the README. A request that the
 * core already resolved to root, because a valve in front of the module valve signed root in, is
 * refused before it runs.
 * <p>
 * A request that asks to upgrade to a WebSocket is never elevated. The GraphQL endpoint of Jahia
 * copies the current user into the socket when it opens and keeps that user for the life of the
 * socket, so no later request, and no end of the elevation, could change it. The handshake runs as
 * the real user, so the socket never holds the target account.
 */
@Component(service = AbstractServletFilter.class, immediate = true)
public class SudoFilter extends AbstractServletFilter {

    /** After the core session filter (-1) and before the URL rewriting (1). */
    static final float ORDER = -0.5f;

    private static final Logger LOGGER = LoggerFactory.getLogger(SudoFilter.class);
    /** Root signed in while the request ran. */
    private static final String VIA_REQUEST = "request";
    /** Root reached this filter: a valve in front of the module valve signed it in. */
    private static final String VIA_FILTER = "filter";
    private static final String UPGRADE_HEADER = "Upgrade";
    private static final String WEBSOCKET_TOKEN = "websocket";
    private static final String TOKEN_SEPARATOR = ",";

    private ElevationService elevationService;
    private JCRSessionFactory sessionFactory;
    private PermissionService permissionService;
    private SecurityEvents securityEvents = new SecurityEvents();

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

    @Reference
    public void setPermissionService(PermissionService permissionService) {
        this.permissionService = permissionService;
    }

    /** The events for a security log; they go nowhere until OSGi gives the service. */
    @Reference
    public void setSecurityEvents(SecurityEvents securityEvents) {
        this.securityEvents = securityEvents;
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
        try {
            doFilterHttp(request, servletResponse, chain);
        } finally {
            endRootSessionIfRootIsDenied(request);
        }
    }

    private void doFilterHttp(HttpServletRequest request, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {
        if (refusesRootThatTheValveDidNotSee(request, servletResponse)) {
            return;
        }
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
            chain.doFilter(request, servletResponse);
            return;
        }
        if (isWebSocketUpgrade(request)) {
            auditWebSocketNotElevated(request, sessionUser, elevation.get().getTargetUser());
            chain.doFilter(request, servletResponse);
            return;
        }
        runAs(request, servletResponse, chain, sessionUser, elevation.get().getTargetUser());
    }

    /**
     * The same test as Tomcat uses to upgrade a request: a token "websocket" in a line of the header
     * "Upgrade", without regard to case.
     */
    private static boolean isWebSocketUpgrade(HttpServletRequest request) {
        Enumeration<String> lines = request.getHeaders(UPGRADE_HEADER);
        while (lines != null && lines.hasMoreElements()) {
            for (String token : lines.nextElement().split(TOKEN_SEPARATOR)) {
                if (WEBSOCKET_TOKEN.equalsIgnoreCase(token.trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void auditWebSocketNotElevated(HttpServletRequest request, JahiaUser realUser, JahiaUser targetUser) {
        SudoAudit.info("sudo: WEBSOCKET_NOT_ELEVATED user={} target={} method={} uri={} mapped-path={} ip={}",
                realUser.getUsername(), targetUser.getUsername(), request.getMethod(), request.getRequestURI(),
                RequestPaths.mappedPath(request), request.getRemoteAddr());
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
        String realName = SudoAudit.cleanText(realUser.getUsername());
        String targetName = SudoAudit.cleanText(targetUser.getUsername());
        request.setAttribute(SudoConstants.REQUEST_ATTR_REAL_USER, realName);
        request.setAttribute(SudoConstants.REQUEST_ATTR_TARGET_USER, targetName);
        SudoAudit.info("sudo: REQUEST user={} target={} method={} uri={} mapped-path={} ip={}", realUser.getUsername(),
                targetUser.getUsername(), request.getMethod(), request.getRequestURI(), RequestPaths.mappedPath(request),
                request.getRemoteAddr());
        Collection<ScopeDefinition> scopesOfRealUser = copyOfCurrentScopes();
        try {
            sessionFactory.setCurrentUser(targetUser);
            // An error here ends the request: it must not run with the identity of one user and
            // the scopes of another.
            permissionService.resetScopes();
            permissionService.initScopes(request);
            MDC.put(SudoConstants.MDC_KEY, realName + " as " + targetName);
            chain.doFilter(request, response);
        } finally {
            endElevatedRequest(request, realUser, targetUser, scopesOfRealUser);
        }
    }

    /** @return the API scopes that Jahia chose for the real user, or null when it chose none */
    private Collection<ScopeDefinition> copyOfCurrentScopes() {
        Collection<ScopeDefinition> current = permissionService.getCurrentScopes();
        return current == null ? null : new HashSet<>(current);
    }

    private void endElevatedRequest(HttpServletRequest request, JahiaUser realUser, JahiaUser targetUser,
            Collection<ScopeDefinition> scopesOfRealUser) {
        try {
            // First, and whatever the next steps do: the thread stops being the target account.
            sessionFactory.setCurrentUser(realUser);
        } finally {
            putBackScopes(scopesOfRealUser);
            MDC.remove(SudoConstants.MDC_KEY);
            guardSession(request, realUser, targetUser);
        }
    }

    /** Never throws: the steps after it must run, and an error would hide the outcome of the request. */
    private void putBackScopes(Collection<ScopeDefinition> scopesOfRealUser) {
        try {
            if (scopesOfRealUser == null) {
                permissionService.resetScopes();
            } else {
                permissionService.setCurrentScopes(scopesOfRealUser);
            }
        } catch (RuntimeException e) {
            LOGGER.error("Cannot put back the API scopes of the real user: the API is closed for the rest of the request", e);
            closeApi();
        }
    }

    /**
     * For Jahia, a thread without a set of scopes passes every API check, and a thread with an
     * empty set passes none. After a failure, the empty set is the safe one.
     */
    private void closeApi() {
        try {
            permissionService.setCurrentScopes(Collections.emptySet());
        } catch (RuntimeException e) {
            LOGGER.error("Cannot close the API after an elevated request", e);
        }
    }

    /**
     * Ends the session of a request that finishes with root in it, when root is refused for this
     * request. A session that held root at the start was already ended by the valve, so this only
     * finds a login made while the request ran. With an elevation the session holds the real user,
     * never root, so an elevated request is not concerned.
     */
    private void endRootSessionIfRootIsDenied(HttpServletRequest request) {
        try {
            RootLoginSettings rootLogin = elevationService.getRootLogin();
            if (RootLoginGate.isBlocked(rootLogin, request) && RootLoginGate.endRootSession(request)) {
                auditRootRefusal(VIA_REQUEST, request, rootLogin);
            }
        } catch (RuntimeException e) {
            LOGGER.error("Cannot check the session for a direct login of root", e);
        }
    }

    /**
     * Refuses a request that the core resolved to root when root is refused for it. The valve of
     * this module refuses root first; it can miss one only when another valve put itself in front
     * of it and signed root in, so this check does not depend on the place of the valve. Before any
     * elevation is applied, the user of the thread is the one that the core resolved: an elevation
     * to root is not concerned. The request does not run, and its session is ended if it holds root.
     *
     * @return true if the request was refused
     */
    private boolean refusesRootThatTheValveDidNotSee(HttpServletRequest request, ServletResponse response) {
        RootLoginSettings rootLogin;
        try {
            JahiaUser user = sessionFactory.getCurrentUser();
            if (user == null || !user.isRoot()) {
                return false;
            }
            rootLogin = elevationService.getRootLogin();
            if (!RootLoginGate.isBlocked(rootLogin, request)) {
                return false;
            }
        } catch (RuntimeException e) {
            // The valve of the module checked root already: this check comes in addition.
            LOGGER.error("Cannot check the request for a direct login of root", e);
            return false;
        }
        try {
            // First, and whatever the next steps do: the thread stops being root.
            sessionFactory.setCurrentUser(null);
        } finally {
            endRefusedRequest(request, response, rootLogin);
        }
        return true;
    }

    /** Never throws: the request is refused whatever happens here. */
    private void endRefusedRequest(HttpServletRequest request, ServletResponse response,
            RootLoginSettings rootLogin) {
        try {
            if (response instanceof HttpServletResponse && !response.isCommitted()) {
                ((HttpServletResponse) response).setStatus(HttpServletResponse.SC_FORBIDDEN);
            }
            RootLoginGate.endRootSession(request);
            auditRootRefusal(VIA_FILTER, request, rootLogin);
        } catch (RuntimeException e) {
            LOGGER.error("Root is refused, but what follows the refusal failed", e);
        }
    }

    private void auditRootRefusal(String via, HttpServletRequest request, RootLoginSettings rootLogin) {
        String address = rootLogin.getClientAddressSource().resolve(request);
        String mappedPath = RequestPaths.mappedPath(request);
        SudoAudit.warn("sudo: ROOT_LOGIN_REFUSED via={} address={} remote={} method={} uri={} mapped-path={}", via,
                address, request.getRemoteAddr(), request.getMethod(), request.getRequestURI(), mappedPath);
        securityEvents.rootLoginRefused(via, address, request.getRemoteAddr(), request.getMethod(), mappedPath);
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
                SudoAudit.error("sudo: SESSION_INVALIDATED an elevated request of {} stored {} in the session",
                        realUser.getLocalPath(), storedPath);
                securityEvents.sessionInvalidated(new Account(realUser.getUsername(), realUser.getLocalPath()),
                        new Account(targetUser.getUsername(), storedPath),
                        "an elevated request stored the target account in the session");
                session.invalidate();
            }
        } catch (IllegalStateException e) {
            LOGGER.debug("The session ended during the elevated request: nothing to check", e);
        } catch (RuntimeException e) {
            // Not thrown further: it would hide the outcome of the request itself.
            LOGGER.error("Cannot check the session after an elevated request", e);
        }
    }
}
