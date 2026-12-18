package org.jahia.community.sudo.command;

import org.jahia.community.sudo.admin.NotificationStatus;
import org.jahia.community.sudo.admin.SettingsAdminService;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.community.sudo.elevation.RevocationReach;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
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
    public void statusShowsWhetherAMailCanBeSentAboutAChange() {
        when(service.getSettings()).thenReturn(SudoSettings.fromProperties(new HashMap<>()));
        SettingsAdminService settings = mock(SettingsAdminService.class);
        when(settings.isFileBacked()).thenReturn(true);
        StatusCommand command = new StatusCommand();
        command.setElevationService(service);
        command.setSettingsAdminService(settings);

        when(settings.notificationStatus()).thenReturn(NotificationStatus.READY);
        String ready = String.valueOf(command.execute());
        when(settings.notificationStatus()).thenReturn(NotificationStatus.MAIL_NOT_CONFIGURED);
        String notConfigured = String.valueOf(command.execute());
        when(settings.notificationStatus()).thenReturn(NotificationStatus.LAST_SEND_FAILED);
        String failed = String.valueOf(command.execute());

        assertTrue(ready, ready.contains("Mail about a change of the configuration: on\n"));
        assertTrue(notConfigured, notConfigured.contains("on; WARNING: no mail can be sent"));
        assertTrue(failed, failed.contains("on; WARNING: the last mail could not be sent"));
        assertTrue(ready, !ready.contains("no file of karaf/etc"));
    }

    @Test
    public void statusWarnsWhenNoFileHoldsTheConfiguration() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("notification.configChange", "false");
        when(service.getSettings()).thenReturn(SudoSettings.fromProperties(properties));
        SettingsAdminService settings = mock(SettingsAdminService.class);
        when(settings.notificationStatus()).thenReturn(NotificationStatus.READY);
        StatusCommand command = new StatusCommand();
        command.setElevationService(service);
        command.setSettingsAdminService(settings);

        String output = String.valueOf(command.execute());

        assertTrue(output, output.contains("Mail about a change of the configuration: off\n"));
        assertTrue(output, output.contains("WARNING: no file of karaf/etc holds this configuration"));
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
    public void revokeAllEndsEveryElevationOfTheCluster() {
        when(service.revokeAll()).thenReturn(RevocationReach.EVERY_NODE);

        String output = revokeAll();

        verify(service).revokeAll();
        assertTrue(output, output.contains("Every elevation is ended"));
        assertTrue(output, output.contains("The other nodes of the cluster end theirs"));
        assertTrue(output, output.contains("learns it when it starts"));
    }

    @Test
    public void revokeAllSaysWhenTheOtherNodesWereNotTold() {
        when(service.revokeAll()).thenReturn(RevocationReach.THIS_NODE_ONLY);

        String output = revokeAll();

        assertTrue(output, output.contains("Every elevation of this node is ended"));
        assertTrue(output, output.contains("run the command on each node"));
    }

    @Test
    public void revokeAllOnASingleServerSpeaksOfNoNode() {
        when(service.revokeAll()).thenReturn(RevocationReach.THIS_SERVER);

        String output = revokeAll();

        assertEquals("Every elevation is ended.", output);
    }

    private String revokeAll() {
        RevokeAllCommand command = new RevokeAllCommand();
        command.setElevationService(service);
        return String.valueOf(command.execute());
    }
}
