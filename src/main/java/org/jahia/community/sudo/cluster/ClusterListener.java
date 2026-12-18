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
}
