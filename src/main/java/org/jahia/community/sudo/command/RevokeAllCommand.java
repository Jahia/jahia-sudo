package org.jahia.community.sudo.command;

import org.apache.karaf.shell.api.action.Action;
import org.apache.karaf.shell.api.action.Command;
import org.apache.karaf.shell.api.action.lifecycle.Reference;
import org.apache.karaf.shell.api.action.lifecycle.Service;
import org.jahia.community.sudo.elevation.ElevationService;

/**
 * {@code sudo:revoke-all}: the emergency stop. It ends the elevations and nothing else: every user
 * stays signed in as themselves.
 */
@Command(scope = "sudo", name = "revoke-all", description = "Ends every elevation granted by this node; users stay signed in")
@Service
public class RevokeAllCommand implements Action {

    @Reference
    private ElevationService elevationService;

    void setElevationService(ElevationService elevationService) {
        this.elevationService = elevationService;
    }

    @Override
    public Object execute() {
        elevationService.revokeAll();
        return "Every elevation granted by this node is ended. In a cluster, run the command on each node.";
    }
}
