/**
 * The values that a phase of the cluster run saves, and that a later phase checks after a node
 * restarted or stopped. Each phase runs in a new Cypress container: these constants are what the
 * phases share. No other spec uses these values.
 */

/** Saved by restart-before, checked by restart-check after the restart of each node. */
export const KEPT_ACROSS_RESTARTS = {durationSeconds: 1234, attemptWindowSeconds: 4321};

/** Saved by down-before while the processing node is stopped, mailed by it after its start. */
export const SAVED_WHILE_DOWN = {durationSeconds: 2345};
