package org.jahia.community.sudo.command;

import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.elevation.ElevationService;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SudoCommandsTest {

    private ElevationService service;

    @Before
    public void setUp() {
        service = mock(ElevationService.class);
        when(service.getProofTypes()).thenReturn(Collections.singletonList("password"));
    }

    @Test
    public void statusShowsTheSettingsTheRulesAndTheWarnings() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.admins.groups", "sudoers");
        properties.put("elevation.maxAttempts", "99");
        when(service.getSettings()).thenReturn(SudoSettings.fromProperties(properties));
        StatusCommand command = new StatusCommand();
        command.setElevationService(service);

        String output = String.valueOf(command.execute());

        assertTrue(output, output.contains("Sudo is enabled"));
        assertTrue(output, output.contains("900 s"));
        assertTrue(output, output.contains("[password]"));
        assertTrue(output, output.contains("rule admins"));
        assertTrue(output, output.contains("sudoers"));
        assertTrue(output, output.contains("WARNING: 'elevation.maxAttempts'"));
        assertTrue(output, output.contains("Direct login of root: allowed"));
        assertTrue(output, output.contains("Proof attempts allowed: "));
        assertTrue(output, output.contains("Minimum age of an authenticator: 86400 s"));
    }

    @Test
    public void statusShowsThatRootIsDeniedAndFromWhereItIsStillAllowed() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.admins.groups", "sudoers");
        properties.put("rootLogin", "deny");
        properties.put("rootLogin.allowedIps", "127.0.0.1, 10.0.0.0/8");
        properties.put("rootLogin.clientIpHeader", "X-Real-IP");
        when(service.getSettings()).thenReturn(SudoSettings.fromProperties(properties));
        StatusCommand command = new StatusCommand();
        command.setElevationService(service);

        String output = String.valueOf(command.execute());

        assertTrue(output, output.contains("Direct login of root: denied, except from [127.0.0.1, 10.0.0.0/8]"));
        assertTrue(output, output.contains("Address of a client: the last address of the header X-Real-IP"));
    }

    @Test
    public void statusShowsThatRootIsDeniedFromEverywhere() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("rule.admins.groups", "sudoers");
        properties.put("rootLogin", "deny");
        when(service.getSettings()).thenReturn(SudoSettings.fromProperties(properties));
        StatusCommand command = new StatusCommand();
        command.setElevationService(service);

        String output = String.valueOf(command.execute());

        assertTrue(output, output.contains("Direct login of root: denied from every address"));
    }

    @Test
    public void statusSaysWhenNobodyCanElevate() {
        when(service.getSettings()).thenReturn(SudoSettings.disabled());
        StatusCommand command = new StatusCommand();
        command.setElevationService(service);

        String output = String.valueOf(command.execute());

        assertTrue(output, output.contains("Sudo is disabled"));
        assertTrue(output, output.contains("nobody can elevate"));
    }

    @Test
    public void revokeAllEndsEveryElevationOfTheNode() {
        RevokeAllCommand command = new RevokeAllCommand();
        command.setElevationService(service);

        String output = String.valueOf(command.execute());

        verify(service).revokeAll();
        assertTrue(output, output.contains("each node"));
    }
}
