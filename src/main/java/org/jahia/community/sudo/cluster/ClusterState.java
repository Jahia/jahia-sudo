package org.jahia.community.sudo.cluster;

/** Whether this node can hear the revocations of the other nodes, and so honour elevations. */
public enum ClusterState {
    /** A single server: no other node can revoke anything. */
    SINGLE_SERVER,
    /** A node of a cluster that has not heard the other nodes yet: it honours no elevation. */
    STARTING,
    /** A node of a cluster that hears the other nodes. */
    READY,
    /** A node of a cluster that cannot listen or send: it honours and grants no elevation. */
    UNAVAILABLE
}
