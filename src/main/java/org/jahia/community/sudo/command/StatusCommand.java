package org.jahia.community.sudo.command;

import org.apache.karaf.shell.api.action.Action;
import org.apache.karaf.shell.api.action.Command;
import org.apache.karaf.shell.api.action.lifecycle.Reference;
import org.apache.karaf.shell.api.action.lifecycle.Service;
import org.jahia.community.sudo.admin.NotificationStatus;
import org.jahia.community.sudo.admin.SettingsAdminService;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.cluster.ClusterState;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;

/**
 * {@code sudo:status}: what the module read from its configuration on this node.
 */
@Command(scope = "sudo", name = "status", description = "Shows the sudo settings, rules and configuration warnings of this node")
@Service
public class StatusCommand implements Action {

    @Reference
    private ElevationService elevationService;

    @Reference(optional = true)
    private SettingsAdminService settingsAdminService;

    void setElevationService(ElevationService elevationService) {
        this.elevationService = elevationService;
    }

    void setSettingsAdminService(SettingsAdminService settingsAdminService) {
        this.settingsAdminService = settingsAdminService;
    }

    @Override
    public Object execute() {
        SudoSettings settings = elevationService.getSettings();
        StringBuilder out = new StringBuilder();
        out.append("Sudo is ").append(settings.isEnabled() ? "enabled" : "disabled").append('\n');
        out.append("Elevation duration: ").append(settings.getDurationSeconds()).append(" s\n");
        out.append("Proof attempts allowed: ").append(settings.getMaxAttempts()).append(" per ")
                .append(settings.getAttemptWindowSeconds()).append(" s\n");
        out.append("Minimum age of an authenticator: ").append(settings.getFactorMinAgeSeconds()).append(" s\n");
        out.append("Proofs that can be checked: ").append(elevationService.getProofTypes()).append('\n');
        ClusterState state = elevationService.getClusterState();
        RootLoginSettings rootLogin = settings.getRootLogin();
        describeCluster(state, rootLogin, out);
        out.append("Direct login of root: ");
        if (state == ClusterState.UNAVAILABLE && rootLogin.opensWhileUnavailable()) {
            out.append("allowed from any address while this node cannot hear the other nodes (the configuration"
                    + " says: ").append(describe(rootLogin)).append(")\n");
        } else {
            out.append(describe(rootLogin)).append('\n');
        }
        if (rootLogin.isDenied() && !rootLogin.getAllowedIps().isEmpty()) {
            out.append("Address of a client: ").append(rootLogin.getClientAddressSource().describe()).append('\n');
        }
        if (settings.getRules().isEmpty()) {
            out.append("No rule: nobody can elevate\n");
        }
        settings.getRules().forEach(rule -> out.append(rule).append('\n'));
        out.append("Mail about a change of the configuration: ").append(describeNotifications(settings)).append('\n');
        if (settingsAdminService != null && !settingsAdminService.isFileBacked()) {
            out.append("WARNING: no file of karaf/etc holds this configuration: Karaf alone keeps a change from "
                    + "the page of the administration, and can lose it when the module is installed again\n");
        }
        settings.getWarnings().forEach(warning -> out.append("WARNING: ").append(warning).append('\n'));
        return out.toString();
    }

    private static void describeCluster(ClusterState state, RootLoginSettings rootLogin, StringBuilder out) {
        if (state == ClusterState.READY) {
            out.append("Cluster: this node hears the other nodes\n");
        } else if (state == ClusterState.STARTING) {
            out.append("Cluster: this node waits for the other nodes; it honours no elevation yet\n");
        } else if (state == ClusterState.UNAVAILABLE) {
            out.append("WARNING: this node cannot hear the other nodes of the cluster: it grants and honours no"
                    + " elevation until it hears them again (root-login=").append(rootLogin.whileUnavailable())
                    .append(')').append(consequence(rootLogin)).append('\n');
        }
    }

    /** @return what the state means for the direct login of root, as the audit line names it */
    private static String consequence(RootLoginSettings rootLogin) {
        if (!rootLogin.isDenied()) {
            return "";
        }
        return rootLogin.opensWhileUnavailable()
                ? ": rootLogin = deny is ignored meanwhile, and root can sign in directly from any address"
                : ": root still signs in directly only from the allowed addresses";
    }

    private String describeNotifications(SudoSettings settings) {
        String state = settings.isNotifyOnConfigChange() ? "on" : "off";
        if (settingsAdminService == null) {
            return state + " (the state of the mail service is unknown)";
        }
        NotificationStatus status = settingsAdminService.notificationStatus();
        switch (status) {
            case READY:
                return state;
            case MAIL_NOT_CONFIGURED:
                return state + "; WARNING: no mail can be sent, the mail service of Jahia is not set up";
            default:
                return state + "; WARNING: the last mail could not be sent";
        }
    }

    private static String describe(RootLoginSettings rootLogin) {
        if (!rootLogin.isDenied()) {
            return "allowed";
        }
        if (rootLogin.getAllowedIps().isEmpty()) {
            return "denied from every address";
        }
        return "denied, except from " + rootLogin.getAllowedIps().getEntries();
    }
}
