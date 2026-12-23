package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.cluster.EndedElevation;

import java.security.SecureRandom;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * An elevation that was granted to a session: who really is signed in, which account they act as,
 * and until when. Immutable.
 * <p>
 * It is kept in the HTTP session as a plain string, not as an object of this class: a session that
 * is serialized or replicated must stay readable when this bundle is stopped or updated, and on
 * every node of a cluster. A text of an earlier version is not read: its elevation ends.
 * <p>
 * Each elevation has its own random identifier of 128 bits. When the module ends one elevation
 * before its expiry, the nodes remember this identifier: a later write of the session that brings
 * the text back cannot bring the elevation back.
 */
public final class Elevation {

    private static final String VERSION = "v3";
    private static final String SEPARATOR = "|";
    private static final Pattern SEPARATOR_PATTERN = Pattern.compile(Pattern.quote(SEPARATOR));
    private static final int FIELD_COUNT = 10;
    private static final long MILLIS_PER_SECOND = 1000L;
    private static final int ID_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String realUserPath;
    private final String targetUserPath;
    private final long grantedAt;
    private final long expiresAt;
    private final String ruleId;
    private final String proof;
    private final String generation;
    private final long epoch;
    private final String id;

    /**
     * A new elevation, with a new random identifier.
     *
     * @param realUserPath   JCR path of the user that is signed in
     * @param targetUserPath JCR path of the account that the user acts as
     * @param grantedAt      time of the grant, in milliseconds
     * @param expiresAt      time at which the elevation ends, in milliseconds
     * @param ruleId         identifier of the rule that allowed the elevation
     * @param proof          type of the proof that the user gave
     * @param stamp          what the elevation was granted under, and is checked against
     * @throws IllegalArgumentException if a value is missing or cannot be stored
     */
    public Elevation(String realUserPath, String targetUserPath, long grantedAt, long expiresAt, String ruleId,
            String proof, Stamp stamp) {
        this.id = newId();
        this.realUserPath = requirePath(realUserPath, "realUserPath");
        this.targetUserPath = requirePath(targetUserPath, "targetUserPath");
        if (expiresAt <= grantedAt) {
            throw new IllegalArgumentException("An elevation must end after it starts");
        }
        this.grantedAt = grantedAt;
        this.expiresAt = expiresAt;
        this.ruleId = requireField(ruleId, "ruleId");
        this.proof = requireField(proof, "proof");
        this.generation = requireField(stamp.generation, "generation");
        this.epoch = stamp.epoch;
    }

    /** The same elevation with another identifier: an elevation that was read back. */
    private Elevation(Elevation source, String id) {
        if (!EndedElevation.isId(id)) {
            throw new IllegalArgumentException("Invalid identifier of an elevation");
        }
        this.id = id;
        this.realUserPath = source.realUserPath;
        this.targetUserPath = source.targetUserPath;
        this.grantedAt = source.grantedAt;
        this.expiresAt = source.expiresAt;
        this.ruleId = source.ruleId;
        this.proof = source.proof;
        this.generation = source.generation;
        this.epoch = source.epoch;
    }

    /**
     * @param id 128 bits in lower-case hexadecimal
     * @return this elevation with the identifier that was read back
     * @throws IllegalArgumentException if the identifier is not valid
     */
    Elevation withId(String id) {
        return new Elevation(this, id);
    }

    /**
     * What an elevation was granted under. Immutable.
     * <p>
     * The generation is the revision of the settings that granted the elevation: every node of a
     * cluster computes the same revision for the same settings, and a change of the settings ends
     * every elevation granted before it. The epoch is the revocation epoch that the granting node
     * knew: a revocation moves the epoch of every node forward, which ends every elevation granted
     * before it.
     */
    public static final class Stamp {
        private final String generation;
        private final long epoch;

        /** @throws IllegalArgumentException if the epoch is negative */
        public Stamp(String generation, long epoch) {
            if (epoch < 0) {
                throw new IllegalArgumentException("The epoch of an elevation cannot be negative");
            }
            this.generation = generation;
            this.epoch = epoch;
        }
    }

    private static String newId() {
        byte[] bytes = new byte[ID_BYTES];
        RANDOM.nextBytes(bytes);
        StringBuilder hex = new StringBuilder(2 * ID_BYTES);
        for (byte value : bytes) {
            hex.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
        }
        return hex.toString();
    }

    private static String requireField(String value, String name) {
        if (value == null || value.isEmpty() || value.contains(SEPARATOR)) {
            throw new IllegalArgumentException("Invalid value for " + name);
        }
        return value;
    }

    private static String requirePath(String value, String name) {
        if (!requireField(value, name).startsWith("/")) {
            throw new IllegalArgumentException(name + " must be an absolute path");
        }
        return value;
    }

    /**
     * @return the form that is stored in the HTTP session
     */
    public String encode() {
        return String.join(SEPARATOR, VERSION, realUserPath, targetUserPath, Long.toString(grantedAt),
                Long.toString(expiresAt), ruleId, proof, generation, Long.toString(epoch), id);
    }

    /**
     * Reads the stored form back.
     *
     * @param encoded the text found in the session, possibly null
     * @return the elevation, or empty if the text is not a valid elevation
     */
    public static Optional<Elevation> decode(String encoded) {
        if (encoded == null) {
            return Optional.empty();
        }
        String[] fields = SEPARATOR_PATTERN.split(encoded, -1);
        if (fields.length != FIELD_COUNT || !VERSION.equals(fields[0])) {
            return Optional.empty();
        }
        try {
            return Optional.of(new Elevation(fields[1], fields[2], Long.parseLong(fields[3]),
                    Long.parseLong(fields[4]), fields[5], fields[6], new Stamp(fields[7], Long.parseLong(fields[8])))
                    .withId(fields[9]));
        } catch (IllegalArgumentException e) {
            // covers NumberFormatException: the text is not an elevation
            return Optional.empty();
        }
    }

    public boolean isExpiredAt(long now) {
        return now >= expiresAt;
    }

    /**
     * @return the number of seconds left at the given time, rounded up, never negative
     */
    public long remainingSecondsAt(long now) {
        long remaining = expiresAt - now;
        return remaining <= 0 ? 0 : (remaining + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND;
    }

    public String getRealUserPath() {
        return realUserPath;
    }

    public String getTargetUserPath() {
        return targetUserPath;
    }

    public long getGrantedAt() {
        return grantedAt;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public String getRuleId() {
        return ruleId;
    }

    public String getProof() {
        return proof;
    }

    public String getGeneration() {
        return generation;
    }

    public long getEpoch() {
        return epoch;
    }

    /** @return the random identifier of this elevation: 128 bits in lower-case hexadecimal */
    public String getId() {
        return id;
    }

    /** @return this elevation as the nodes remember it once it is ended; an expiry before 1970 counts as expired */
    public EndedElevation ended() {
        return new EndedElevation(id, Math.max(1L, expiresAt), epoch);
    }
}
