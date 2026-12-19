/** The message for a failure that has no code of the module: a network or GraphQL error. */
export const GENERIC_ERROR_KEY = 'errors.generic';

/** The error codes of sudo.elevate, as the README of the module lists them. */
const KNOWN_CODES = Object.freeze([
    'PROOF_FAILED',
    'THROTTLED',
    'NOT_ALLOWED',
    'PROOF_UNAVAILABLE',
    'TARGET_UNAVAILABLE',
    'DISABLED',
    'ALREADY_ROOT',
    'NOT_SESSION_AUTHENTICATED',
    'CLUSTER_UNAVAILABLE',
    'ELEVATION_LIMIT'
]);

/**
 * @param {string|null|undefined} code the field `error` of a refused operation
 * @returns {string} the key of the message to show
 */
export const errorKeyFor = code => (KNOWN_CODES.includes(code) ? `errors.${code}` : GENERIC_ERROR_KEY);
