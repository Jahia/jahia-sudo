package org.jahia.community.sudo.command;

import org.apache.karaf.shell.api.action.Action;
import org.apache.karaf.shell.api.action.Command;
import org.apache.karaf.shell.api.action.lifecycle.Reference;
import org.apache.karaf.shell.api.action.lifecycle.Service;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.elevation.ElevationService;

/**
 * {@code sudo:status}: what the module read from its configuration on this node.
 */
@Command(scope = "sudo", name = "status", description = "Shows the sudo settings, rules and configuration warnings of this node")
@Service
public class StatusCommand implements Action {

    @Reference
    private ElevationService elevationService;

    void setElevationService(ElevationService elevationService) {
        this.elevationService = elevationService;
    }

    @Override
    public Object execute() {
        SudoSettings settings = elevationService.getSettings();
        StringBuilder out = new StringBuilder();
        out.append("Sudo is ").append(settings.isEnabled() ? "enabled" : "disabled").append('\n');
        out.append("Elevation duration: ").append(settings.getDurationSeconds()).append(" s\n");
        out.append("Failed proofs allowed: ").append(settings.getMaxAttempts()).append(" per ")
                .append(settings.getAttemptWindowSeconds()).append(" s\n");
        out.append("Proofs that can be checked: ").append(elevationService.getProofTypes()).append('\n');
        if (settings.getRules().isEmpty()) {
            out.append("No rule: nobody can elevate\n");
        }
        settings.getRules().forEach(rule -> out.append(rule).append('\n'));
        settings.getWarnings().forEach(warning -> out.append("WARNING: ").append(warning).append('\n'));
        return out.toString();
    }
}
