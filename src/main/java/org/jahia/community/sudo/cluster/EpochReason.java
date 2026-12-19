package org.jahia.community.sudo.cluster;

import java.util.Locale;
import java.util.Optional;

/** Why a node sends its revocation epoch. */
public enum EpochReason {

    /** An operator ended every elevation, with the command sudo:revoke-all. */
    REVOKE,
    /** The settings changed on the sending node: every elevation granted before is ended. */
    SETTINGS,
    /** The answer to a node that starts. */
    SYNC,
    /**
     * The list of the elevations that the sending node ended one by one is full: instead of
     * forgetting one, the node ended every elevation.
     */
    LIST_FULL;

    /** @return the name in a message and in the audit */
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Optional<EpochReason> fromLabel(String label) {
        for (EpochReason reason : values()) {
            if (reason.label().equals(label)) {
                return Optional.of(reason);
            }
        }
        return Optional.empty();
    }
}
