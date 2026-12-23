package org.jahia.community.sudo.cluster;

/**
 * A component of the module that reads the messages of the other nodes of the cluster.
 */
public interface ClusterListener {

    /**
     * A valid message of another node. It runs on a thread of the cluster: it must be short, and it
     * must not throw.
     */
    void onMessage(ClusterMessage message);

    /** The node can now send and receive messages. It runs at once if it can already. */
    default void onConnected() {
        // nothing to do by default
    }

    /**
     * @return true for the listener that merges the epochs of the other nodes: the node honours
     *         elevations once such a listener heard an epoch of another node
     */
    default boolean readsEpochs() {
        return false;
    }

    /** The timer of the node: about every 30 seconds while the node can talk to the others. */
    default void onHeartbeat() {
        // nothing to do by default
    }

    /**
     * @return what the node does with the direct login of root while it cannot hear the other
     *         nodes, for the audit line that says so; null when this listener does not decide it
     */
    default String rootLoginWhileUnavailable() {
        return null;
    }

    /** The clock of the node: about every 5 seconds. */
    default void onTick() {
        // nothing to do by default
    }
}
