package org.jahia.community.sudo.graphql;

import graphql.GraphQLContext;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLTypeExtension;
import graphql.schema.DataFetchingEnvironment;
import org.jahia.community.sudo.admin.Confirmation;
import org.jahia.community.sudo.admin.FormField;
import org.jahia.community.sudo.admin.InvalidInputException;
import org.jahia.community.sudo.admin.SaveOutcome;
import org.jahia.community.sudo.admin.SaveInput;
import org.jahia.community.sudo.admin.SaveRequest;
import org.jahia.community.sudo.admin.SettingsAccessDeniedException;
import org.jahia.community.sudo.admin.SettingsAdminService;
import org.jahia.community.sudo.elevation.ElevationError;
import org.jahia.community.sudo.elevation.ElevationResult;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.community.sudo.elevation.ElevationStatus;
import org.jahia.community.sudo.elevation.ElevationTarget;
import org.jahia.community.sudo.elevation.ProofOption;
import org.jahia.modules.graphql.provider.dxm.DXGraphQLExtensionsProvider;
import org.jahia.modules.graphql.provider.dxm.DXGraphQLProvider;
import org.jahia.modules.graphql.provider.dxm.DataFetchingException;
import org.jahia.modules.graphql.provider.dxm.util.ContextUtil;
import org.jahia.osgi.BundleUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import javax.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SudoGraphQLTest {

    private static final long EXPIRES_AT = 1_800_000_000_000L;

    private MockedStatic<BundleUtils> bundleUtils;
    private MockedStatic<ContextUtil> contextUtil;
    private ElevationService service;
    private HttpServletRequest request;
    private DataFetchingEnvironment environment;

    @Before
    public void setUp() {
        service = mock(ElevationService.class);
        request = mock(HttpServletRequest.class);
        environment = mock(DataFetchingEnvironment.class);
        GraphQLContext context = GraphQLContext.newContext().build();
        when(environment.getGraphQlContext()).thenReturn(context);
        bundleUtils = mockStatic(BundleUtils.class);
        contextUtil = mockStatic(ContextUtil.class);
        bundleUtils.when(() -> BundleUtils.getOsgiService(ElevationService.class, null)).thenReturn(service);
        contextUtil.when(() -> ContextUtil.getHttpServletRequest(context)).thenReturn(request);
    }

    @After
    public void tearDown() {
        bundleUtils.close();
        contextUtil.close();
    }

    @Test
    public void theModuleAddsOneEntryPointToEachRootType() throws Exception {
        // One field named "sudo" on each root type; every operation is nested under it.
        assertEquals(DXGraphQLProvider.Query.class,
                SudoQueryExtension.class.getAnnotation(GraphQLTypeExtension.class).value());
        assertEquals(DXGraphQLProvider.Mutation.class,
                SudoMutationExtension.class.getAnnotation(GraphQLTypeExtension.class).value());
        for (Class<?> extension : new Class<?>[]{SudoQueryExtension.class, SudoMutationExtension.class}) {
            List<Method> fields = Arrays.stream(extension.getDeclaredMethods())
                    .filter(method -> method.isAnnotationPresent(GraphQLField.class)).collect(Collectors.toList());
            assertEquals(extension.getSimpleName(), 1, fields.size());
            assertEquals("sudo", fields.get(0).getAnnotation(GraphQLName.class).value());
        }
        assertEquals(SudoQuery.class, SudoQueryExtension.sudo().getClass());
        assertEquals(SudoMutation.class, SudoMutationExtension.sudo().getClass());
        assertTrue(new SudoGraphQLProvider() instanceof DXGraphQLExtensionsProvider);
    }

    @Test
    public void statusReportsAnElevatedSession() {
        when(service.status(request)).thenReturn(ElevationStatus.elevated("alice", "root", EXPIRES_AT, 840L));

        SudoStatus status = new SudoQuery().status(environment);

        assertTrue(status.isElevated());
        assertEquals("alice", status.getRealUser());
        assertEquals("root", status.getTargetUser());
        assertEquals("2027-01-15T08:00:00Z", status.getExpiresAt());
        assertEquals(840, status.getRemainingSeconds());
    }

    @Test
    public void statusReportsASessionThatIsNotElevated() {
        when(service.status(request)).thenReturn(ElevationStatus.notElevated("alice"));

        SudoStatus status = new SudoQuery().status(environment);

        assertFalse(status.isElevated());
        assertEquals("alice", status.getRealUser());
        assertNull(status.getTargetUser());
        assertNull(status.getExpiresAt());
        assertEquals(0, status.getRemainingSeconds());
    }

    @Test
    public void elevatePassesTheArgumentsToTheServiceAndReturnsItsAnswer() {
        when(service.elevate(request, "password", "s3cret", "root")).thenReturn(
                ElevationResult.success(ElevationStatus.elevated("alice", "root", EXPIRES_AT, 900L)));

        SudoResult result = new SudoMutation().elevate("s3cret", "password", "root", environment);

        assertTrue(result.isSuccess());
        assertNull(result.getError());
        assertTrue(result.getStatus().isElevated());
    }

    @Test
    public void elevateReturnsTheReasonOfARefusalAsItsName() {
        when(service.elevate(request, null, "wrong", null)).thenReturn(
                ElevationResult.refused(ElevationError.PROOF_FAILED, ElevationStatus.notElevated("alice")));

        SudoResult result = new SudoMutation().elevate("wrong", null, null, environment);

        assertFalse(result.isSuccess());
        assertEquals("PROOF_FAILED", result.getError());
        assertFalse(result.getStatus().isElevated());
    }

    @Test
    public void dropEndsTheElevation() {
        when(service.drop(request)).thenReturn(ElevationResult.success(ElevationStatus.notElevated("alice")));

        SudoResult result = new SudoMutation().drop(environment);

        assertTrue(result.isSuccess());
        verify(service).drop(request);
    }

    @Test
    public void targetsGivesWhatTheServiceAnswersForTheRealUser() {
        when(service.targets(request)).thenReturn(List.of(new ElevationTarget("root", 900L,
                List.of(new ProofOption("password", true), new ProofOption("totp", false)))));

        List<SudoTarget> targets = new SudoQuery().targets(environment);

        assertEquals(1, targets.size());
        assertEquals("root", targets.get(0).getName());
        assertEquals(900, targets.get(0).getDurationSeconds());
        List<SudoProof> proofs = targets.get(0).getProofs();
        assertEquals("password", proofs.get(0).getType());
        assertTrue(proofs.get(0).isAvailable());
        assertEquals("totp", proofs.get(1).getType());
        assertFalse(proofs.get(1).isAvailable());
    }

    @Test
    public void theScopeOfThePagesOfJahiaOpensEachTypeOfTheModule() throws Exception {
        String scope;
        try (java.io.InputStream in = getClass().getResourceAsStream(
                "/META-INF/configurations/org.jahia.bundles.api.authorization-jahia-sudo.yml")) {
            scope = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        for (Class<?> type : new Class<?>[]{SudoQuery.class, SudoMutation.class, SudoResult.class, SudoStatus.class,
                SudoTarget.class, SudoProof.class, GqlSudoSettings.class, GqlSudoRule.class, GqlSudoIssue.class,
                GqlSudoSaveResult.class}) {
            String name = type.getAnnotation(GraphQLName.class).value();
            assertTrue(name, scope.contains("- api: \"graphql." + name + "\""));
        }
    }

    @Test
    public void targetsIsEmptyWhenTheServiceGivesNothing() {
        when(service.targets(request)).thenReturn(List.of());

        assertTrue(new SudoQuery().targets(environment).isEmpty());
    }

    @Test(expected = DataFetchingException.class)
    public void failsCleanlyWhenTheServiceIsNotAvailable() {
        bundleUtils.when(() -> BundleUtils.getOsgiService(ElevationService.class, null)).thenReturn(null);

        new SudoQuery().status(environment);
    }

    @Test(expected = DataFetchingException.class)
    public void failsCleanlyOutsideAnHttpRequest() {
        contextUtil.when(() -> ContextUtil.getHttpServletRequest(environment.getGraphQlContext())).thenReturn(null);

        new SudoMutation().drop(environment);
    }

    private SettingsAdminService settingsService() {
        SettingsAdminService settings = mock(SettingsAdminService.class);
        bundleUtils.when(() -> BundleUtils.getOsgiService(SettingsAdminService.class, null)).thenReturn(settings);
        return settings;
    }

    private static GqlSudoSettingsInput input() {
        return new GqlSudoSettingsInput(true, 600, 3, 600, 0,
                List.of(new GqlSudoRuleInput("admins", List.of("alice"), null, "root", List.of("password"))), "allow", null, null, null,
                false, true);
    }

    @Test
    public void theSettingsOfAUserWithoutThePermissionAreAPlainRefusal() throws Exception {
        when(settingsService().read(request)).thenThrow(new SettingsAccessDeniedException());

        SudoQuery query = new SudoQuery();

        DataFetchingException refused = assertThrows(DataFetchingException.class, () -> query.settings(environment));

        assertEquals("Access denied", refused.getMessage());
    }

    @Test
    public void aSaveOfAUserWithoutThePermissionIsAPlainRefusal() {
        when(settingsService().save(eq(request), any(SaveInput.class))).thenThrow(new SettingsAccessDeniedException());

        GqlSudoSettingsInput form = input();
        SudoMutation mutation = new SudoMutation();

        DataFetchingException refused = assertThrows(DataFetchingException.class,
                () -> mutation.saveSettings(form, "rev", null, null, null, null, environment));

        assertEquals("Access denied", refused.getMessage());
    }

    @Test
    public void aSaveSendsTheFormTheRevisionAndTheConfirmations() {
        SettingsAdminService settings = settingsService();
        SaveOutcome outcome = mock(SaveOutcome.class);
        when(outcome.getStatus()).thenReturn(SaveOutcome.Status.SAVED);
        when(settings.save(eq(request), any(SaveInput.class))).thenReturn(outcome);

        GqlSudoSaveResult result = new SudoMutation().saveSettings(input(), "rev-1", true, false, null, null, environment);

        SaveRequest save = sentRequest(settings);
        assertEquals("SAVED", result.getStatus());
        assertEquals("rev-1", save.getRevision());
        assertEquals(Set.of(Confirmation.ROOT_LOGIN_DENY), save.getConfirmed());
        assertEquals(Integer.valueOf(600), save.getForm().getDurationSeconds());
        assertEquals("alice", save.getForm().getRules().get(0).getUsers().get(0));
        assertEquals("root", save.getForm().getRules().get(0).getTarget());
        assertTrue("without the arguments of GraphQL, every field counts as given", save.getOmitted().isEmpty());
    }

    @Test
    public void aMissingNumberIsRefusedByTheCheckOfTheModule() {
        GqlSudoSettingsInput missing = new GqlSudoSettingsInput(true, null, 3, 600, 0, null, "allow", null, null, null,
                false, true);

        // No value: the form writes an empty value, which the check of the module refuses.
        assertEquals(null, missing.toForm().getDurationSeconds());
    }

    /** @return what the service reads from the input that the mutation gave it */
    private SaveRequest sentRequest(SettingsAdminService settings) {
        ArgumentCaptor<SaveInput> input = ArgumentCaptor.forClass(SaveInput.class);
        verify(settings).save(eq(request), input.capture());
        return input.getValue().toRequest();
    }

    private SettingsAdminService savingService() {
        SettingsAdminService settings = settingsService();
        SaveOutcome outcome = mock(SaveOutcome.class);
        when(outcome.getStatus()).thenReturn(SaveOutcome.Status.INVALID);
        when(settings.save(eq(request), any(SaveInput.class))).thenReturn(outcome);
        return settings;
    }

    @Test
    public void aNullKeyToRemoveGivesAccessDeniedToAUserWithoutThePermission() {
        when(settingsService().save(eq(request), any(SaveInput.class))).thenThrow(new SettingsAccessDeniedException());
        GqlSudoSettingsInput form = input();
        SudoMutation mutation = new SudoMutation();
        List<String> withNull = Arrays.asList("rootLogin.clientIpHeader", null);

        DataFetchingException refused = assertThrows(DataFetchingException.class,
                () -> mutation.saveSettings(form, "rev", null, null, null, withNull, environment));

        assertEquals("Access denied", refused.getMessage());
    }

    @Test
    public void aNullItemOrAListTooLongIsInputThatCannotBeRead() {
        SettingsAdminService settings = savingService();
        List<String> manyAddresses = java.util.Collections.nCopies(SudoMutation.MAX_LIST_ITEMS + 1, "10.0.0.1");
        GqlSudoSettingsInput nullRule = new GqlSudoSettingsInput(true, 600, 3, 600, 0,
                Arrays.asList((GqlSudoRuleInput) null), "allow", null, null, null, false, true);
        GqlSudoSettingsInput tooMany = new GqlSudoSettingsInput(true, 600, 3, 600, 0, null, "allow", manyAddresses,
                null, null, false, true);
        GqlSudoSettingsInput nullUser = new GqlSudoSettingsInput(true, 600, 3, 600, 0,
                List.of(new GqlSudoRuleInput("admins", Arrays.asList("alice", null), null, "root", List.of("password"))),
                "allow", null, null, null, false, true);

        SudoMutation mutation = new SudoMutation();
        mutation.saveSettings(input(), "rev", null, null, null, Arrays.asList((String) null), environment);
        mutation.saveSettings(nullRule, "rev", null, null, null, null, environment);
        mutation.saveSettings(tooMany, "rev", null, null, null, null, environment);
        mutation.saveSettings(nullUser, "rev", null, null, null, null, environment);

        ArgumentCaptor<SaveInput> inputs = ArgumentCaptor.forClass(SaveInput.class);
        verify(settings, org.mockito.Mockito.times(4)).save(eq(request), inputs.capture());
        List<String> fields = inputs.getAllValues().stream().map(input -> assertThrows(InvalidInputException.class,
                input::toRequest).getField()).collect(Collectors.toList());
        assertEquals(List.of("removeKeys", "rules.0", "allowedIps", "rules.0.users"), fields);
    }

    @Test
    public void aFieldThatTheRequestOmitsIsNamedAndAnExplicitNullIsNot() {
        SettingsAdminService settings = savingService();
        java.util.Map<String, Object> given = new java.util.HashMap<>();
        given.put("enabled", true);
        given.put("rootLogin", "deny");
        given.put("trustContainerAddress", false);
        given.put("notifyOnConfigChange", true);
        given.put("maxAttempts", 3);
        given.put("clientIpHeader", null);
        when(environment.getArgument("settings")).thenReturn(given);

        new SudoMutation().saveSettings(input(), "rev", null, null, true, null, environment);

        SaveRequest save = sentRequest(settings);
        assertEquals(java.util.EnumSet.of(FormField.DURATION, FormField.ATTEMPT_WINDOW, FormField.FACTOR_MIN_AGE,
                FormField.RULES, FormField.ALLOWED_IPS, FormField.CLIENT_IP_POSITION), save.getOmitted());
        assertEquals(Set.of(Confirmation.CLIENT_ADDRESS), save.getConfirmed());
    }
}
