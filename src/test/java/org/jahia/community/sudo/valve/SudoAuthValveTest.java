package org.jahia.community.sudo.valve;

import org.jahia.community.sudo.elevation.ActiveElevation;
import org.jahia.community.sudo.elevation.Elevation;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.params.valves.AuthValveContext;
import org.jahia.pipelines.Pipeline;
import org.jahia.pipelines.valves.Valve;
import org.jahia.pipelines.valves.ValveContext;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.usermanager.JahiaUser;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;

import javax.servlet.http.HttpServletRequest;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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

        valve = new SudoAuthValve();
        valve.setAuthPipeline(pipeline);
        valve.setElevationService(elevationService);
    }

    private static JahiaUser user(String name) {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn(name);
        when(user.getName()).thenReturn(name);
        when(user.getLocalPath()).thenReturn("/users/" + name);
        return user;
    }

    private void elevateAliceToRoot() {
        Elevation elevation = new Elevation("/users/alice", "/users/root", 1L, 2L, "admins", "password", "g");
        when(elevationService.resolve(request, alice)).thenReturn(Optional.of(new ActiveElevation(elevation, root)));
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
        elevateAliceToRoot();

        valve.invoke(authContext, valveContext);

        InOrder order = inOrder(valveContext, sessionFactory);
        order.verify(valveContext).invokeNext(authContext);
        order.verify(sessionFactory).setCurrentUser(root);
    }

    @Test
    public void appliesTheElevationToTheAccessCheckOfTheSystemTools() throws Exception {
        // That check runs the pipeline itself and does not put its context on the request.
        elevateAliceToRoot();

        valve.invoke(authContext, valveContext);

        verify(sessionFactory).setCurrentUser(root);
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
        valve.invoke(authContext, valveContext);

        verify(sessionFactory, never()).setCurrentUser(any());
    }

    @Test
    public void stepsAsideWhenTheRequestCarriedItsOwnCredentials() throws Exception {
        elevateAliceToRoot();
        when(authContext.isAuthRetrievedFromSession()).thenReturn(false);

        valve.invoke(authContext, valveContext);

        verify(elevationService, never()).resolve(any(), any());
        verify(sessionFactory, never()).setCurrentUser(any());
    }

    @Test
    public void stepsAsideForGuestAndForNoUser() throws Exception {
        JahiaUser guest = user("guest");
        when(sessionFactory.getCurrentUser()).thenReturn(guest);
        valve.invoke(authContext, valveContext);

        when(sessionFactory.getCurrentUser()).thenReturn(null);
        valve.invoke(authContext, valveContext);

        verify(elevationService, never()).resolve(any(), any());
    }

    @Test
    public void anErrorMeansNoElevationAndNeverAFailedAuthentication() throws Exception {
        when(elevationService.resolve(any(), any())).thenThrow(new IllegalStateException("boom"));

        valve.invoke(authContext, valveContext);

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
}
