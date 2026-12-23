package org.jahia.community.sudo.cluster;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One elevation that the module ended before its expiry: its identifier, its expiry and the
 * revocation epoch that it was granted under. Immutable.
 * <p>
 * A node remembers it, and tells it to the other nodes, so that a later write of the HTTP session
 * that brings back the record of this elevation cannot bring back the elevation. It names an
 * elevation to refuse, never one to honour.
 */
public final class EndedElevation {

    private static final Pattern ID_PATTERN = Pattern.compile("[0-9a-f]{32}");

    private final String id;
    private final long expiresAt;
    private final long epoch;

    /**
     * @param id        the identifier of the elevation: 128 bits in lower-case hexadecimal
     * @param expiresAt the time at which the elevation would have ended, in milliseconds
     * @param epoch     the revocation epoch that the elevation was granted under
     * @throws IllegalArgumentException if a value cannot name an elevation
     */
    public EndedElevation(String id, long expiresAt, long epoch) {
        if (!isId(id)) {
            throw new IllegalArgumentException("Invalid identifier of an elevation");
        }
        if (expiresAt <= 0 || epoch < 0) {
            throw new IllegalArgumentException("Invalid expiry or epoch of an elevation");
        }
        this.id = id;
        this.expiresAt = expiresAt;
        this.epoch = epoch;
    }

    /** @return true if the text can be the identifier of an elevation */
    public static boolean isId(String value) {
        return value != null && ID_PATTERN.matcher(value).matches();
    }

    public String getId() {
        return id;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public long getEpoch() {
        return epoch;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof EndedElevation)) {
            return false;
        }
        EndedElevation that = (EndedElevation) other;
        return id.equals(that.id) && expiresAt == that.expiresAt && epoch == that.epoch;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, expiresAt, epoch);
    }

    @Override
    public String toString() {
        return id + ":" + expiresAt + ":" + epoch;
    }
}
