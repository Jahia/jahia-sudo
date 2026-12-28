package org.jahia.community.sudo.valve;

import org.jahia.community.sudo.audit.RequestPaths;
import org.jahia.community.sudo.audit.SecurityEvents;
import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.community.sudo.rootlogin.RootLoginGate;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;
import org.jahia.params.valves.AuthValveContext;
import org.jahia.params.valves.BaseAuthValve;
import org.jahia.params.valves.LoginEngineAuthValveImpl;
import org.jahia.pipelines.Pipeline;
import org.jahia.pipelines.PipelineException;
import org.jahia.pipelines.valves.ValveContext;
import org.jahia.services.usermanager.JahiaUser;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * First valve of the authentication pipeline. Being first, it runs after all the others have
 * resolved the user, because each valve calls the next one from inside itself.
 * <p>
 * It applies an elevation to the runs of the pipeline that are not the one of the core session
 * filter. In the core that is the filter that protects the system tools: it runs the pipeline
 * itself, before the session filter. Up to Jahia 8.2.3.7 it keeps its login in the HTTP session and
 * skips the pipeline on the next requests; the {@code ShiroSessionFilter} of this module removes
 * that login around each request, so this valve is asked on every guarded request. The run of the
 * session filter is left alone on purpose: that filter stores the user it gets in the session, so
 * the servlet filter of this module switches the identity after it.
 * <p>
 * It also holds the block of the direct root login, for every run of the pipeline. When the
 * operator denied that login, a request is refused as root in two places: before the other valves,
 * if it brings the name of root with a password, so that the password is never checked; and after
 * them, if any valve resolved root, whatever the way (a session, a cookie, a token, single
 * sign-on). An elevation to root is not a direct login and still works.
 */
@Component(service = SudoAuthValve.class, immediate = true)
public class SudoAuthValve extends BaseAuthValve {

    static final String VALVE_ID = "sudoAuthValve";

    private static final Logger LOGGER = LoggerFactory.getLogger(SudoAuthValve.class);
    private static final int FIRST = 0;
    private static final String VIA_SESSION = "session";
    private static final String VIA_VALVE = "valve";
    /** The login page of the core, which its access check of the system tools also sends to. */
    private static final String LOGIN_PAGE = "/cms/login";

    private Pipeline authPipeline;
    private ElevationService elevationService;
    private JahiaUserManagerService userManager;
    private SecurityEvents securityEvents = new SecurityEvents();

    @Reference(service = Pipeline.class, target = "(type=authentication)")
    public void setAuthPipeline(Pipeline authPipeline) {
        this.authPipeline = authPipeline;
    }

    @Reference
    public void setElevationService(ElevationService elevationService) {
        this.elevationService = elevationService;
    }

    @Reference
    public void setUserManager(JahiaUserManagerService userManager) {
        this.userManager = userManager;
    }

    /** The events for a security log; they go nowhere until OSGi gives the service. */
    @Reference
    public void setSecurityEvents(SecurityEvents securityEvents) {
        this.securityEvents = securityEvents;
    }

    @Activate
    public void activate() {
        setId(VALVE_ID);
        setEnabled(true);
        removeValve(authPipeline);
        addValve(authPipeline, FIRST, null, null);
        LOGGER.info("Sudo valve added at the head of the authentication pipeline");
    }

    @Deactivate
    public void deactivate() {
        removeValve(authPipeline);
        LOGGER.info("Sudo valve removed from the authentication pipeline");
    }

    @Override
    public void invoke(Object context, ValveContext valveContext) throws PipelineException {
        if (!isEnabled() || !(context instanceof AuthValveContext)) {
            valveContext.invokeNext(context);
            return;
        }
        AuthValveContext authContext = (AuthValveContext) context;
        HttpServletRequest request = authContext.getRequest();
        SudoSettings settings = elevationService.getSettings();
        if (settings.isEnabled() && runsBeforeTheSessionFilter(request)) {
            // The session filter of the core clears the identity of the thread before its run of
            // the pipeline. The access check of the system tools runs the pipeline earlier, reads
            // that identity afterwards, and clears nothing: when no valve finds a user, an
            // identity that an earlier request left on the thread counts as the user. A request
            // that the check refused can leave one there, and during an elevation it is the
            // target account. This run gets the same clean start as the run of the session filter.
            authContext.getSessionFactory().setCurrentUser(null);
        }
        // Deny is ignored while this node of a cluster cannot grant an elevation: root is never locked out.
        RootLoginSettings rootLogin = elevationService.getRootLogin();
        boolean rootRefused = request != null && RootLoginGate.isBlocked(rootLogin, request);
        if (rootRefused && refusesRootCredentials(authContext, rootLogin)) {
            // The other valves do not run: nothing checks the password.
            return;
        }
        valveContext.invokeNext(context);
        if (rootRefused && refusesRootUser(authContext, rootLogin)) {
            return;
        }
        try {
            applyElevation(authContext);
        } catch (RuntimeException e) {
            LOGGER.error("Cannot read the elevation of the session: the request goes on without it", e);
        }
    }

    /**
     * Refuses a request that brings the name of root and a password, before the password is checked.
     * The request goes on with no user, and the login servlet answers as for a wrong password.
     */
    private boolean refusesRootCredentials(AuthValveContext authContext, RootLoginSettings rootLogin) {
        HttpServletRequest request = authContext.getRequest();
        String via;
        try {
            via = RootLoginGate.rootCredentialsIn(request, userManager.getRootUserName());
        } catch (RuntimeException e) {
            // Not a reason to fail the request: the user that the pipeline resolves is checked next.
            LOGGER.warn("Cannot read the credentials of the request: the user it resolves to is checked instead", e);
            return false;
        }
        if (via == null) {
            return false;
        }
        try {
            if (RootLoginGate.VIA_FORM.equals(via)) {
                request.setAttribute(LoginEngineAuthValveImpl.VALVE_RESULT, LoginEngineAuthValveImpl.UNKNOWN_USER);
            }
            endRootSession(authContext);
            auditRefusal(via, request, rootLogin);
        } catch (RuntimeException e) {
            LOGGER.error("The login of root is refused, but what follows the refusal failed", e);
        }
        return true;
    }

    /**
     * Refuses the user that the other valves resolved, if it is root. The request goes on with no
     * user. A session that holds root is ended; the session of another user is left alone.
     */
    private boolean refusesRootUser(AuthValveContext authContext, RootLoginSettings rootLogin) {
        JahiaUser user = authContext.getSessionFactory().getCurrentUser();
        if (user == null || !user.isRoot()) {
            return false;
        }
        // First, and whatever the next steps do: the request stops being root.
        authContext.getSessionFactory().setCurrentUser(null);
        HttpServletRequest request = authContext.getRequest();
        try {
            endRootSession(authContext);
            if (LoginEngineAuthValveImpl.OK.equals(request.getAttribute(LoginEngineAuthValveImpl.VALVE_RESULT))) {
                request.setAttribute(LoginEngineAuthValveImpl.VALVE_RESULT, LoginEngineAuthValveImpl.UNKNOWN_USER);
            }
            auditRefusal(authContext.isAuthRetrievedFromSession() ? VIA_SESSION : VIA_VALVE, request, rootLogin);
        } catch (RuntimeException e) {
            LOGGER.error("Root is refused, but what follows the refusal failed", e);
        }
        return true;
    }

    /** A valve is the one that its identifier names, as for every valve of the core. */
    @Override
    public boolean equals(Object obj) {
        return super.equals(obj);
    }

    @Override
    public int hashCode() {
        return super.hashCode();
    }

    /**
     * Ends the session of the request if it holds root. In the access check of the system tools,
     * the Shiro filter of the core would then keep the refused request in the session that just
     * ended, and fail the request with an error. The valve answers with the login page instead: an
     * answer that is sent ends that check, and the page is not shown.
     */
    private static void endRootSession(AuthValveContext authContext) {
        HttpServletRequest request = authContext.getRequest();
        if (RootLoginGate.endRootSession(request) && runsBeforeTheSessionFilter(request)) {
            sendToTheLoginPage(request, authContext.getResponse());
        }
    }

    private static void sendToTheLoginPage(HttpServletRequest request, HttpServletResponse response) {
        if (response == null || response.isCommitted()) {
            return;
        }
        try {
            response.sendRedirect(request.getContextPath() + LOGIN_PAGE);
        } catch (IOException e) {
            // Root stays refused: only the answer is lost.
            LOGGER.warn("Cannot send the refused request to the login page", e);
        }
    }

    private void auditRefusal(String via, HttpServletRequest request, RootLoginSettings rootLogin) {
        // "address" is what the allow-list was asked about, and "remote" what the container gives:
        // they differ behind a proxy, and "address=-" means that the module knows no address.
        String address = rootLogin.getClientAddressSource().resolve(request);
        String mappedPath = RequestPaths.mappedPath(request);
        SudoAudit.warn("sudo: ROOT_LOGIN_REFUSED via={} address={} remote={} method={} uri={} mapped-path={}", via,
                address, request.getRemoteAddr(), request.getMethod(), request.getRequestURI(), mappedPath);
        securityEvents.rootLoginRefused(via, address, request.getRemoteAddr(), request.getMethod(), mappedPath);
    }

    /**
     * The session filter of the core puts its context on the request before it runs the pipeline.
     * A run that finds no context there comes before that filter.
     */
    private static boolean runsBeforeTheSessionFilter(HttpServletRequest request) {
        return request != null && request.getAttribute(AuthValveContext.class.getName()) == null;
    }

    private void applyElevation(AuthValveContext authContext) {
        HttpServletRequest request = authContext.getRequest();
        if (request == null || request.getAttribute(AuthValveContext.class.getName()) == authContext) {
            // The run of the core session filter: the servlet filter handles it.
            return;
        }
        if (!authContext.isAuthRetrievedFromSession()) {
            return;
        }
        JahiaUser user = authContext.getSessionFactory().getCurrentUser();
        if (user == null || JahiaUserManagerService.isGuest(user)) {
            return;
        }
        elevationService.resolve(request, user).ifPresent(active -> {
            authContext.getSessionFactory().setCurrentUser(active.getTargetUser());
            SudoAudit.info("sudo: ACCESS_CHECK user={} target={} method={} uri={} mapped-path={}", user.getUsername(),
                    active.getTargetUser().getUsername(), request.getMethod(), request.getRequestURI(),
                    RequestPaths.mappedPath(request));
        });
    }
}
