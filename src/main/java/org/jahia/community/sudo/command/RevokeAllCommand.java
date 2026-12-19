package org.jahia.community.sudo.command;

import org.apache.karaf.shell.api.action.Action;
import org.apache.karaf.shell.api.action.Command;
import org.apache.karaf.shell.api.action.lifecycle.Reference;
import org.apache.karaf.shell.api.action.lifecycle.Service;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.community.sudo.cluster.SudoCluster;
import org.jahia.community.sudo.elevation.RevocationReach;
import org.jahia.community.sudo.elevation.RevocationReport;

import java.util.List;

/**
 * {@code sudo:revoke-all}: the emergency stop. It ends the elevations and nothing else: every user
 * stays signed in as themselves.
 */
@Command(scope = "sudo", name = "revoke-all", description = "Ends every elevation, on every node of a cluster; users stay signed in")
@Service
public class RevokeAllCommand implements Action {

    private static final long MILLIS_PER_SECOND = 1000L;
    private static final long WAIT_SECONDS = RevocationReport.ACK_WAIT_MILLIS / MILLIS_PER_SECOND;
    private static final long SILENCE_SECONDS = SudoCluster.NODE_SILENCE_MILLIS / MILLIS_PER_SECOND;
    private static final long HEARTBEAT_SECONDS = SudoCluster.HEARTBEAT_MILLIS / MILLIS_PER_SECOND;

    @Reference
    private ElevationService elevationService;

    void setElevationService(ElevationService elevationService) {
        this.elevationService = elevationService;
    }

    @Override
    public Object execute() {
        RevocationReport report = elevationService.revokeAll();
        String text = describe(report);
        if (!report.isKept() || report.getReach() == RevocationReach.THIS_NODE_ONLY) {
            // A failure that the operator must see: Karaf prints the error and the command fails.
            throw new IllegalStateException(text);
        }
        return text;
    }

    static String describe(RevocationReport report) {
        StringBuilder text = new StringBuilder();
        if (report.getReach() == RevocationReach.THIS_NODE_ONLY) {
            text.append("ERROR: every elevation of this node is ended, but the other nodes of the cluster could not be"
                    + " told: run the command on each node.");
        } else {
            text.append("Every elevation is ended");
            text.append(report.getReach() == RevocationReach.EVERY_NODE ? " on this node." : ".");
        }
        if (report.getReach() == RevocationReach.EVERY_NODE) {
            text.append("\nNodes that acknowledged within ").append(WAIT_SECONDS).append(" seconds: ")
                    .append(names(report.getAcknowledged())).append('.');
            if (!report.getSilent().isEmpty()) {
                text.append("\nNodes heard in the last ").append(SILENCE_SECONDS).append(" seconds that did not"
                        + " acknowledge: ").append(names(report.getSilent())).append('.');
            }
            text.append("\nJahia does not give the number of nodes of the cluster. A node that this message did not"
                    + " reach ends its elevations when it hears the other nodes again: within ")
                    .append(HEARTBEAT_SECONDS).append(" seconds once it is connected, or when it starts.");
        }
        if (!report.isKept()) {
            text.append("\nERROR: this node could not keep the revocation in karaf/data. See the audit log.");
        }
        return text.toString();
    }

    private static String names(List<String> nodes) {
        return nodes.isEmpty() ? "none" : String.join(", ", nodes);
    }
}
