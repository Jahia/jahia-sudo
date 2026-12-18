package org.jahia.community.sudo.elevation;

import java.util.Collections;
import java.util.List;

/**
 * An account that the real user of a session may act as, with the proofs that the rules accept
 * for it. Immutable.
 */
public final class ElevationTarget {

    private final String name;
    private final long durationSeconds;
    private final List<ProofOption> proofs;

    /**
     * @param name            name of the target account, as the rule gives it
     * @param durationSeconds how long an elevation to this account lasts
     * @param proofs          the types of proof that the rules accept for it
     */
    public ElevationTarget(String name, long durationSeconds, List<ProofOption> proofs) {
        this.name = name;
        this.durationSeconds = durationSeconds;
        this.proofs = proofs == null ? Collections.emptyList() : List.copyOf(proofs);
    }

    public String getName() {
        return name;
    }

    public long getDurationSeconds() {
        return durationSeconds;
    }

    /** @return the types of proof, in the order of the rules; cannot be modified */
    public List<ProofOption> getProofs() {
        return proofs;
    }
}
