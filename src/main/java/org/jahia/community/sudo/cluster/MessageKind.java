package org.jahia.community.sudo.cluster;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The kinds of message that the nodes of a cluster send each other, with the fields that each one
 * carries besides the node that sends it.
 */
public enum MessageKind {

    /** Every elevation granted before this revocation epoch is ended: fields epoch and reason. */
    EPOCH(Set.of(ClusterMessage.FIELD_EPOCH, ClusterMessage.FIELD_REASON)),
    /** A node starts and asks the others for their revocation epoch. */
    SYNC(Set.of()),
    /** A proof failed on the sending node: field user, the path of the real user. */
    FAILURE(Set.of(ClusterMessage.FIELD_USER)),
    /** The sending node saves the settings from the page: fields user and revision. */
    SAVED(Set.of(ClusterMessage.FIELD_USER, ClusterMessage.FIELD_REVISION)),
    /** The sending node ended its elevations for a revocation of every elevation: field epoch. */
    ACK(Set.of(ClusterMessage.FIELD_EPOCH)),
    /**
     * The sending node ended these elevations one by one, before their expiry: field elevations, a
     * list of identifiers with their expiry and epoch. A node refuses them until they expire.
     */
    ENDED(Set.of(ClusterMessage.FIELD_ELEVATIONS)),
    /**
     * The sending node granted an elevation to a user: field user, the SHA-256 digest of the path of
     * the real user. Each node counts it in the budget of grants of that user.
     */
    GRANTED(Set.of(ClusterMessage.FIELD_USER));

    private final Set<String> fields;

    MessageKind(Set<String> fields) {
        this.fields = fields;
    }

    /** @return the fields of this kind, besides the kind and the node */
    Set<String> fields() {
        return fields;
    }

    /** @return the name in a message */
    String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Optional<MessageKind> fromLabel(String label) {
        for (MessageKind kind : values()) {
            if (kind.label().equals(label)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }
}
