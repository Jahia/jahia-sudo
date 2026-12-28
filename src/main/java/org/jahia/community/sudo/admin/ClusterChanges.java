package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.cluster.ClusterListener;
import org.jahia.community.sudo.cluster.ClusterMessage;
import org.jahia.community.sudo.cluster.MessageKind;
import org.jahia.community.sudo.cluster.SudoCluster;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * Tells where each change of the configuration came from, in a cluster as on a single server.
 * <p>
 * A save of the page announces its revision on this node, and to the other nodes in a message, with
 * the name of its user. A node that reads a change with an announced revision knows its author and
 * its node. The message and the replicated change can arrive in either order: a change with no
 * announcement waits a short time for one before it counts as a change of the file. On a single
 * server, a change never waits. A message only names an author: it never changes the settings.
 */
final class ClusterChanges implements ClusterListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClusterChanges.class);

    private final ConfigChangeTracker tracker;
    private final SudoCluster cluster;
    private final MailScheduler scheduler;
    private final Consumer<ConfigChange> reporter;
    private final UnannouncedChanges unannounced = new UnannouncedChanges();

    /**
     * @param cluster   the messages of the cluster; null on a server that has none
     * @param scheduler runs the end of the wait of a change
     * @param reporter  audits a change whose origin is known, and mails it
     */
    ClusterChanges(ConfigChangeTracker tracker, SudoCluster cluster, MailScheduler scheduler,
            Consumer<ConfigChange> reporter) {
        this.tracker = tracker;
        this.cluster = cluster;
        this.scheduler = scheduler;
        this.reporter = reporter;
    }

    private boolean isCluster() {
        return cluster != null && cluster.isActive();
    }

    /** A save of the page on this node writes this revision. */
    void announceSave(String revision, String user, String address) {
        tracker.expect(revision, user, address);
        if (isCluster()) {
            try {
                cluster.publish(ClusterMessage.saved(cluster.nodeId(), SudoAudit.cleanText(user), revision));
            } catch (IllegalArgumentException e) {
                // A name whose message would pass the limit of its length: the message is not cut,
                // and the other nodes report the change as a change of the file.
                LOGGER.debug("The save cannot be announced to the other nodes", e);
            }
        }
    }

    /**
     * A change that the module read. A change of the file waits for an announcement in a cluster,
     * and goes to the reporter at once otherwise.
     *
     * @param revision the revision of the settings after the change
     */
    void route(String revision, ConfigChange change) {
        if (change.isEmpty()) {
            return;
        }
        if (change.getOrigin() != ConfigChange.Origin.FILE || !isCluster()) {
            reporter.accept(change);
            return;
        }
        unannounced.hold(revision, change).forEach(reporter);
        try {
            scheduler.schedule(() -> {
                if (unannounced.release(revision, change)) {
                    reporter.accept(change);
                }
            }, UnannouncedChanges.PAIRING_MILLIS);
        } catch (RejectedExecutionException e) {
            LOGGER.debug("The module stops: the change is reported now", e);
            if (unannounced.release(revision, change)) {
                reporter.accept(change);
            }
        }
    }

    /** The module stops: every change that waits is reported now. */
    void stop() {
        unannounced.releaseAll().forEach(reporter);
    }

    @Override
    public void onMessage(ClusterMessage message) {
        if (message.getKind() != MessageKind.SAVED) {
            return;
        }
        // The change can be here already: it waits for this message. Otherwise the message waits for it.
        Optional<ConfigChange> waiting = unannounced.claim(message.getRevision());
        if (waiting.isPresent()) {
            reporter.accept(waiting.get().fromCluster(message.getUser(), message.getNode()));
        } else {
            tracker.expectFromCluster(message.getRevision(), message.getUser(), message.getNode());
        }
    }
}
