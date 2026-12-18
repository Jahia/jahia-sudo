package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.cluster.ClusterListener;
import org.jahia.community.sudo.cluster.ClusterMessage;
import org.jahia.community.sudo.cluster.EpochReason;
import org.jahia.community.sudo.cluster.SudoCluster;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.throttle.AttemptLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Supplier;

/**
 * What the elevations of a node share with the other nodes of a cluster: the revocation epoch and
 * the failed proofs.
 * <p>
 * A message of another node can only end elevations or count a failed proof: it never starts nor
 * extends an elevation, and it never changes the settings. A node that sends false messages can
 * end every elevation, or refuse the elevations of a user for one window: an operator of a node
 * can already do both with sudo:revoke-all and with wrong proofs.
 */
final class ClusterElevations implements ClusterListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClusterElevations.class);
    private static final long MILLIS_PER_SECOND = 1000L;

    private final SudoCluster cluster;
    private final Revocation revocation;
    private final AttemptLimiter limiter;
    private final Supplier<SudoSettings> settings;

    ClusterElevations(SudoCluster cluster, Revocation revocation, AttemptLimiter limiter,
            Supplier<SudoSettings> settings) {
        this.cluster = cluster;
        this.revocation = revocation;
        this.limiter = limiter;
        this.settings = settings;
    }

    /**
     * Listens to the other nodes.
     *
     * @return what stops the listening
     */
    Runnable subscribeTo() {
        return cluster.subscribe(this);
    }

    /** @return the identifier of this node in the cluster; null on a single server */
    String nodeId() {
        return cluster.nodeId();
    }

    /** @return true when Jahia runs in a cluster, even when this node cannot talk to the others */
    boolean isClusterOn() {
        return cluster.isClusterOn();
    }

    /**
     * Tells the other nodes the new epoch of this node.
     *
     * @return true if the message left for the other nodes
     */
    boolean announceEpoch(long epoch, EpochReason reason) {
        return cluster.isActive() && cluster.publish(ClusterMessage.epoch(cluster.nodeId(), epoch, reason));
    }

    /** Tells the other nodes that a proof of the user failed on this node. */
    void announceFailure(String userPath) {
        if (!cluster.isActive()) {
            return;
        }
        try {
            cluster.publish(ClusterMessage.failure(cluster.nodeId(), userPath));
        } catch (IllegalArgumentException e) {
            // A path that a message cannot carry: the failure counts on this node only.
            LOGGER.debug("The failed proof cannot be told to the other nodes", e);
        }
    }

    /**
     * The node can talk to the others: it asks for their epoch, which it may have missed while it was
     * stopped or cut off, and it tells its own, which they may have missed. An epoch is merged by
     * its maximum, so telling it again changes nothing.
     */
    @Override
    public void onConnected() {
        cluster.publish(ClusterMessage.sync(cluster.nodeId()));
        long epoch = revocation.current();
        if (epoch > 0) {
            announceEpoch(epoch, EpochReason.SYNC);
        }
    }

    @Override
    public void onMessage(ClusterMessage message) {
        switch (message.getKind()) {
            case EPOCH:
                onEpoch(message);
                break;
            case SYNC:
                onSync(message.getNode());
                break;
            case FAILURE:
                onFailure(message);
                break;
            default:
                // A save of the settings: the settings service reads it.
                break;
        }
    }

    private void onEpoch(ClusterMessage message) {
        Revocation.Merge merge = revocation.merge(message.getEpoch());
        if (merge == Revocation.Merge.REFUSED) {
            cluster.reportIgnored("EPOCH_IN_THE_FUTURE");
        } else if (merge == Revocation.Merge.MOVED && message.getReason() == EpochReason.REVOKE) {
            SudoAudit.warn("sudo: REVOKED_ALL via=cluster node={} every elevation granted before is ended",
                    message.getNode());
        } else if (merge == Revocation.Merge.MOVED) {
            SudoAudit.info("sudo: ELEVATIONS_ENDED via=cluster node={} reason={}", message.getNode(),
                    message.getReason().label());
        }
    }

    private void onSync(String node) {
        long epoch = revocation.current();
        if (epoch > 0 && revocation.claimSyncReply(node)) {
            announceEpoch(epoch, EpochReason.SYNC);
        }
    }

    private void onFailure(ClusterMessage message) {
        SudoSettings current = settings.get();
        if (!current.isEnabled()) {
            return;
        }
        limiter.recordFailure(message.getUser(), current.getMaxAttempts(),
                current.getAttemptWindowSeconds() * MILLIS_PER_SECOND);
        SudoAudit.info("sudo: PROOF_FAILURE_COUNTED via=cluster node={} path={}", message.getNode(),
                message.getUser());
    }
}
