package org.jahia.community.sudo.elevation;

/**
 * What a session can know about its own elevation. Immutable.
 */
public final class ElevationStatus {

    private final boolean elevated;
    private final String realUser;
    private final String targetUser;
    private final long expiresAt;
    private final long remainingSeconds;

    private ElevationStatus(boolean elevated, String realUser, String targetUser, long expiresAt,
            long remainingSeconds) {
        this.elevated = elevated;
        this.realUser = realUser;
        this.targetUser = targetUser;
        this.expiresAt = expiresAt;
        this.remainingSeconds = remainingSeconds;
    }

    /**
     * @param realUser name of the user that is signed in, null for an anonymous request
     * @return the status of a session that is not elevated
     */
    public static ElevationStatus notElevated(String realUser) {
        return new ElevationStatus(false, realUser, null, 0L, 0L);
    }

    /**
     * @return the status of an elevated session
     */
    public static ElevationStatus elevated(String realUser, String targetUser, long expiresAt, long remainingSeconds) {
        return new ElevationStatus(true, realUser, targetUser, expiresAt, remainingSeconds);
    }

    public boolean isElevated() {
        return elevated;
    }

    /** @return name of the user that is signed in, null for an anonymous request */
    public String getRealUser() {
        return realUser;
    }

    /** @return name of the account that the session acts as, null when not elevated */
    public String getTargetUser() {
        return targetUser;
    }

    /** @return time at which the elevation ends, in milliseconds; 0 when not elevated */
    public long getExpiresAt() {
        return expiresAt;
    }

    public long getRemainingSeconds() {
        return remainingSeconds;
    }
}
