package org.jahia.community.sudo.command;

import org.apache.karaf.shell.api.action.Action;
import org.apache.karaf.shell.api.action.Command;
import org.apache.karaf.shell.api.action.lifecycle.Reference;
import org.apache.karaf.shell.api.action.lifecycle.Service;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.community.sudo.elevation.RevocationReach;

/**
 * {@code sudo:revoke-all}: the emergency stop. It ends the elevations and nothing else: every user
 * stays signed in as themselves.
 */
@Command(scope = "sudo", name = "revoke-all", description = "Ends every elevation, on every node of a cluster; users stay signed in")
@Service
public class RevokeAllCommand implements Action {

    @Reference
    private ElevationService elevationService;

    void setElevationService(ElevationService elevationService) {
        this.elevationService = elevationService;
    }

    @Override
    public Object execute() {
        RevocationReach reach = elevationService.revokeAll();
        if (reach == RevocationReach.EVERY_NODE) {
            return "Every elevation is ended. The other nodes of the cluster end theirs when they get the message of"
                    + " this node; a node that is stopped learns it when it starts.";
        }
        if (reach == RevocationReach.THIS_NODE_ONLY) {
            return "Every elevation of this node is ended, but the other nodes of the cluster could not be told:"
                    + " run the command on each node.";
        }
        return "Every elevation is ended.";
    }
}
