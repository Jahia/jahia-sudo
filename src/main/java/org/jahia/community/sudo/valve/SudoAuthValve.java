package org.jahia.community.sudo.valve;

import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.params.valves.AuthValveContext;
import org.jahia.params.valves.BaseAuthValve;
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

/**
 * First valve of the authentication pipeline. Being first, it runs after all the others have
 * resolved the user, because each valve calls the next one from inside itself.
 * <p>
 * It applies an elevation to the runs of the pipeline that are not the one of the core session
 * filter. In the core that is the filter that protects the system tools: it runs the pipeline
 * itself, before the session filter, and never stores the user in the HTTP session. The run of the
 * session filter is left alone on purpose: that filter stores the user it gets in the session, so
 * the servlet filter of this module switches the identity after it.
 */
@Component(service = SudoAuthValve.class, immediate = true)
public class SudoAuthValve extends BaseAuthValve {

    static final String VALVE_ID = "sudoAuthValve";

    private static final Logger LOGGER = LoggerFactory.getLogger(SudoAuthValve.class);
    private static final int FIRST = 0;

    private Pipeline authPipeline;
    private ElevationService elevationService;

    @Reference(service = Pipeline.class, target = "(type=authentication)")
    public void setAuthPipeline(Pipeline authPipeline) {
        this.authPipeline = authPipeline;
    }

    @Reference
    public void setElevationService(ElevationService elevationService) {
        this.elevationService = elevationService;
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
        valveContext.invokeNext(context);
        if (!isEnabled() || !(context instanceof AuthValveContext)) {
            return;
        }
        try {
            applyElevation((AuthValveContext) context);
        } catch (RuntimeException e) {
            LOGGER.error("Cannot read the elevation of the session: the request goes on without it", e);
        }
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
            SudoAudit.LOG.info("sudo: ACCESS_CHECK user={} target={} method={} uri={}",
                    SudoAudit.clean(user.getUsername()), SudoAudit.clean(active.getTargetUser().getUsername()),
                    SudoAudit.clean(request.getMethod()), SudoAudit.clean(request.getRequestURI()));
        });
    }
}
