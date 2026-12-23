package org.jahia.community.sudo.elevation;

/** Which elevations a revocation of every elevation reached. */
public enum RevocationReach {
    /** A single server: every elevation is ended. */
    THIS_SERVER,
    /** A cluster: this node ended its elevations and told the other nodes, which end theirs. */
    EVERY_NODE,
    /** A cluster: this node ended its elevations, but the other nodes were not told. */
    THIS_NODE_ONLY
}
