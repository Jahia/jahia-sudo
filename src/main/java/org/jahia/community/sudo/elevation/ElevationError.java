package org.jahia.community.sudo.elevation;

/**
 * Why an elevation was refused. The name of the value is what the API returns.
 */
public enum ElevationError {
    /** The module is disabled in its configuration. */
    DISABLED,
    /** The request is anonymous, or it carried credentials of its own instead of a session. */
    NOT_SESSION_AUTHENTICATED,
    /** The user is root: there is nothing to elevate to. */
    ALREADY_ROOT,
    /** No rule lets this user become this target with this type of proof. */
    NOT_ALLOWED,
    /** No installed module can check this type of proof. */
    PROOF_UNAVAILABLE,
    /** The proof was wrong. */
    PROOF_FAILED,
    /** Too many wrong proofs: wait for the end of the attempt window. */
    THROTTLED,
    /** The target account does not exist or is locked. */
    TARGET_UNAVAILABLE,
    /** A node of a cluster that cannot hear the other nodes grants no elevation. */
    CLUSTER_UNAVAILABLE,
    /**
     * The user started too many elevations in a short time: wait for the window of the budget, the
     * duration of an elevation and two minutes.
     */
    ELEVATION_LIMIT
}
