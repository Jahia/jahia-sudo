package org.jahia.community.sudo.admin;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * Follows the configuration that the module reads, and tells where each change came from.
 * <p>
 * The page announces the revision that its save writes. When the module then reads a configuration
 * with this revision, the change came from the page, and from the user who saved it. In a cluster,
 * the page of another node announces its save in a message: the change then came from that node.
 * Any other change came from somewhere else, most often an edit of the file, and its author is
 * unknown. Thread-safe.
 */
final class ConfigChangeTracker {

    /** How long a save of the page waits for the module to read it, before its change counts as a change of the file. */
    static final long PENDING_PATIENCE_MILLIS = 60_000L;
    /** Saves of the page that may wait at the same time; an older one beyond it counts as a change of the file. */
    static final int MAX_PENDING = 16;

    private final LongSupplier clock;
    private Map<String, String> current = Collections.emptyMap();
    private String currentRevision = ConfigProperties.revision(Collections.emptyMap());
    /** True from a start with no configuration and no earlier snapshot until the first file that holds a key of the module. */
    private boolean awaitsFirstFile;
    /** The saves of the page that the module did not read yet, by revision, oldest first. */
    private final Map<String, Pending> pending = new LinkedHashMap<>();

    ConfigChangeTracker(LongSupplier clock) {
        this.clock = clock;
    }

    /** The configuration that the module read when it started: it is not a change. */
    synchronized void start(Map<String, String> properties) {
        current = Collections.unmodifiableMap(new TreeMap<>(properties));
        currentRevision = ConfigProperties.revision(properties);
        notifyAll();
    }

    /**
     * Tells that the module started on a fresh installation: it read none of its keys, and it kept no
     * snapshot of an earlier run. The first file that then reaches it is its start, not a change.
     */
    synchronized void startedWithoutConfiguration() {
        awaitsFirstFile = ConfigProperties.known(current).isEmpty();
    }

    /**
     * @param properties the configuration that the module reads now
     * @return the change from the configuration before; its list of keys is empty when nothing that
     *         the module reads changed. The first file of a fresh installation has the origin INSTALLATION.
     */
    synchronized ConfigChange update(Map<String, String> properties) {
        long now = clock.getAsLong();
        String revision = ConfigProperties.revision(properties);
        pending.values().removeIf(save -> now > save.deadline);
        Pending save = pending.remove(revision);
        boolean holdsKeys = !ConfigProperties.known(properties).isEmpty();
        ConfigChange.Origin fileOrigin = awaitsFirstFile && holdsKeys ? ConfigChange.Origin.INSTALLATION
                : ConfigChange.Origin.FILE;
        awaitsFirstFile = awaitsFirstFile && !holdsKeys;
        ConfigChange change = save == null ? ConfigChange.of(current, properties, fileOrigin, null, now)
                : ConfigChange.of(current, properties, save.origin(), save.user, save.node, now)
                        .from(save.address);
        current = Collections.unmodifiableMap(new TreeMap<>(properties));
        currentRevision = revision;
        notifyAll();
        return change;
    }

    /**
     * Announces the revision that a save of the page writes, and who saves it.
     *
     * @param address the address of the client that saves
     */
    synchronized void expect(String revision, String user, String address) {
        expect(revision, user, null, address);
    }

    /**
     * Announces the revision that a save of the page of another node writes.
     *
     * @param node the node of the cluster where the user saves
     */
    synchronized void expectFromCluster(String revision, String user, String node) {
        expect(revision, user, node, null);
    }

    private void expect(String revision, String user, String node, String address) {
        pending.remove(revision);
        pending.put(revision, new Pending(user, node, address, clock.getAsLong() + PENDING_PATIENCE_MILLIS));
        while (pending.size() > MAX_PENDING) {
            pending.remove(pending.keySet().iterator().next());
        }
    }

    /** Forgets a save that did not reach the configuration. */
    synchronized void forget(String revision) {
        pending.remove(revision);
    }

    /**
     * Waits until the module read a configuration with this revision.
     *
     * @return true if it did within the time given
     */
    synchronized boolean awaitRevision(String revision, long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (!currentRevision.equals(revision)) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                return false;
            }
            wait(left);
        }
        return true;
    }

    /** A save of the page that the module did not read yet. Immutable. */
    private static final class Pending {
        private final String user;
        /** The node of the cluster where the page saved; null for this node. */
        private final String node;
        /** The address of the client that saved; null for a save on another node. */
        private final String address;
        private final long deadline;

        private Pending(String user, String node, String address, long deadline) {
            this.user = user;
            this.node = node;
            this.address = address;
            this.deadline = deadline;
        }

        private ConfigChange.Origin origin() {
            return node == null ? ConfigChange.Origin.PAGE : ConfigChange.Origin.CLUSTER;
        }
    }
}
