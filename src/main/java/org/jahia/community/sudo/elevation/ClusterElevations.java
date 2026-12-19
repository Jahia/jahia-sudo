package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.cluster.ClusterListener;
import org.jahia.community.sudo.cluster.ClusterMessage;
import org.jahia.community.sudo.cluster.ClusterState;
import org.jahia.community.sudo.cluster.EpochReason;
import org.jahia.community.sudo.cluster.SudoCluster;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.throttle.AttemptLimiter;
import org.jahia.community.sudo.throttle.RateBudget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * What the elevations of a node share with the other nodes of a cluster: the revocation epoch and
 * the failed proofs.
 * <p>
 * A message of another node can only end elevations or count a failed proof: it never starts nor
 * extends an elevation, and it never changes the settings. A node that sends false messages can
 * end every elevation, or refuse the elevations of a user for one window: an operator of a node
 * can already do both with sudo:revoke-all and with wrong proofs. What such messages cost this node
 * is bounded: a few audit lines a minute, one write of the state a second, a few answers a second.
 */
final class ClusterElevations implements ClusterListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClusterElevations.class);
    private static final long MILLIS_PER_SECOND = 1000L;
    /** The audit lines that the messages of other nodes may write in a minute, for each kind of line. */
    static final int AUDIT_LINES_PER_MINUTE = 10;
    private static final long MINUTE_MILLIS = 60_000L;
    /** The acknowledgements that this node sends in a second, whoever revokes. */
    private static final int ACKS_PER_SECOND = 5;

    private final SudoCluster cluster;
    private final Revocation revocation;
    private final AttemptLimiter limiter;
    private final Supplier<SudoSettings> settings;
    private final RateBudget failureLines;
    private final RateBudget endedLines;
    private final RateBudget acksSent;
    private final Object ackLock = new Object();
    private final Set<String> acknowledged = new TreeSet<>();
    private long awaitedEpoch = -1L;
    private volatile long ackWaitMillis = RevocationReport.ACK_WAIT_MILLIS;

    ClusterElevations(SudoCluster cluster, Revocation revocation, AttemptLimiter limiter,
            Supplier<SudoSettings> settings, LongSupplier clock) {
        this.cluster = cluster;
        this.revocation = revocation;
        this.limiter = limiter;
        this.settings = settings;
        this.failureLines = new RateBudget(clock, AUDIT_LINES_PER_MINUTE, MINUTE_MILLIS);
        this.endedLines = new RateBudget(clock, AUDIT_LINES_PER_MINUTE, MINUTE_MILLIS);
        this.acksSent = new RateBudget(clock, ACKS_PER_SECOND, MILLIS_PER_SECOND);
    }

    /** Replaces how long a revocation waits for the answers of the other nodes; for tests. */
    void setAckWaitMillis(long millis) {
        ackWaitMillis = millis;
    }

    /** @return true when this node may grant and honour elevations: it hears the revocations of the other nodes */
    boolean allowsElevations() {
        return cluster.allowsElevations();
    }

    /** @return whether this node can hear the other nodes */
    ClusterState state() {
        return cluster.state();
    }

    /** @return the nodes that this node heard lately */
    Set<String> recentNodes() {
        return cluster.recentNodes();
    }

    /** Collects the acknowledgements of a revocation that is about to be told. */
    void expectAcks(long epoch) {
        synchronized (ackLock) {
            awaitedEpoch = epoch;
            acknowledged.clear();
        }
    }

    /**
     * Waits until every expected node acknowledged the revocation, or until the wait is over.
     *
     * @param expected the nodes that this node heard lately
     * @return the nodes that acknowledged, sorted
     */
    List<String> awaitAcks(Set<String> expected) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ackWaitMillis);
        synchronized (ackLock) {
            try {
                long left = deadline - System.nanoTime();
                while (!acknowledged.containsAll(expected) && left > 0) {
                    TimeUnit.NANOSECONDS.timedWait(ackLock, left);
                    left = deadline - System.nanoTime();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            awaitedEpoch = -1L;
            return new ArrayList<>(acknowledged);
        }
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
     * The node can talk to the others: the cluster asked for their epoch, which it may have missed
     * while it was stopped or cut off, and it tells its own, which they may have missed. An epoch is merged by
     * its maximum, so telling it again changes nothing.
     */
    @Override
    public void onConnected() {
        tellCurrentEpoch();
    }

    @Override
    public boolean readsEpochs() {
        return true;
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
            case ACK:
                onAck(message);
                break;
            default:
                // A save of the settings: the settings service reads it.
                break;
        }
    }

    /** The timer of the node: it tells its epoch again, so that a node that missed a message learns it. */
    @Override
    public void onHeartbeat() {
        tellCurrentEpoch();
    }

    /** Tells the epoch of this node, if it has one. An epoch is merged by its maximum, so a repeat changes nothing. */
    private void tellCurrentEpoch() {
        long epoch = revocation.current();
        if (epoch > 0) {
            announceEpoch(epoch, EpochReason.SYNC);
        }
    }

    @Override
    public void onTick() {
        revocation.flush();
    }

    private void onEpoch(ClusterMessage message) {
        Revocation.Merge merge = revocation.merge(message.getEpoch());
        if (merge == Revocation.Merge.REFUSED) {
            cluster.reportIgnored("EPOCH_IN_THE_FUTURE");
            return;
        }
        if (message.getReason() == EpochReason.REVOKE && acksSent.tryAcquire()) {
            cluster.publish(ClusterMessage.ack(cluster.nodeId(), message.getEpoch()));
        }
        if (merge != Revocation.Merge.MOVED) {
            // A repeat that changes nothing, such as the timer of another node: no audit line.
            return;
        }
        long silenced = endedLines.admit();
        if (silenced == RateBudget.REFUSED) {
            return;
        }
        String more = silenced > 0 ? " silenced=" + silenced : "";
        if (message.getReason() == EpochReason.REVOKE) {
            SudoAudit.warn("sudo: REVOKED_ALL via=cluster node={} every elevation granted before is ended{}",
                    message.getNode(), more);
        } else {
            SudoAudit.info("sudo: ELEVATIONS_ENDED via=cluster node={} reason={}{}", message.getNode(),
                    message.getReason().label(), more);
        }
    }

    private void onAck(ClusterMessage message) {
        synchronized (ackLock) {
            if (message.getEpoch() == awaitedEpoch && acknowledged.size() < SudoCluster.MAX_NODES) {
                acknowledged.add(message.getNode());
                ackLock.notifyAll();
            }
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
        // Each failure counts; the audit names at most a few in a minute, then how many it did not name.
        long silenced = failureLines.admit();
        if (silenced != RateBudget.REFUSED) {
            SudoAudit.info("sudo: PROOF_FAILURE_COUNTED via=cluster node={} path={}{}", message.getNode(),
                    message.getUser(), silenced > 0 ? " silenced=" + silenced : "");
        }
    }
}
