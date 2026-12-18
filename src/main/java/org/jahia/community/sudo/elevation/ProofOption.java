package org.jahia.community.sudo.elevation;

/**
 * One type of proof that a rule accepts for a target, and whether this server can check it now.
 * Immutable.
 */
public final class ProofOption {

    private final String type;
    private final boolean available;

    /**
     * @param type      the type of proof, as a rule names it
     * @param available true if a verifier of this type is installed
     */
    public ProofOption(String type, boolean available) {
        this.type = type;
        this.available = available;
    }

    public String getType() {
        return type;
    }

    public boolean isAvailable() {
        return available;
    }
}
