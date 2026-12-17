package org.jahia.community.sudo.elevation;

/**
 * Outcome of a call that changes the elevation of a session. Immutable.
 */
public final class ElevationResult {

    private final ElevationError error;
    private final ElevationStatus status;

    private ElevationResult(ElevationError error, ElevationStatus status) {
        this.error = error;
        this.status = status;
    }

    public static ElevationResult success(ElevationStatus status) {
        return new ElevationResult(null, status);
    }

    public static ElevationResult refused(ElevationError error, ElevationStatus status) {
        return new ElevationResult(error, status);
    }

    public boolean isSuccess() {
        return error == null;
    }

    /** @return the reason of the refusal, null on success */
    public ElevationError getError() {
        return error;
    }

    /** @return the state of the session after the call */
    public ElevationStatus getStatus() {
        return status;
    }
}
