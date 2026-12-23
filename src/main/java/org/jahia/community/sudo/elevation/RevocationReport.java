package org.jahia.community.sudo.elevation;

import java.util.Collections;
import java.util.List;

/** What a revocation of every elevation did: which nodes it reached, and whether the node kept it. Immutable. */
public final class RevocationReport {

    /** How long a revocation waits for the acknowledgements of the other nodes. */
    public static final long ACK_WAIT_MILLIS = 3_000L;

    private final RevocationReach reach;
    private final boolean kept;
    private final List<String> acknowledged;
    private final List<String> silent;

    /**
     * @param reach        which elevations the revocation reached
     * @param kept         true if the node kept the revocation for its next start
     * @param acknowledged the nodes that told that they ended their elevations
     * @param silent       the nodes that this node heard lately and that did not answer in time
     */
    public RevocationReport(RevocationReach reach, boolean kept, List<String> acknowledged, List<String> silent) {
        this.reach = reach;
        this.kept = kept;
        this.acknowledged = Collections.unmodifiableList(List.copyOf(acknowledged));
        this.silent = Collections.unmodifiableList(List.copyOf(silent));
    }

    public RevocationReach getReach() {
        return reach;
    }

    /** @return true if the node kept the revocation for its next start */
    public boolean isKept() {
        return kept;
    }

    /** @return the nodes that told that they ended their elevations, sorted */
    public List<String> getAcknowledged() {
        return acknowledged;
    }

    /** @return the nodes heard lately that did not answer in time, sorted */
    public List<String> getSilent() {
        return silent;
    }
}
