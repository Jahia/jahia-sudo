/**
 * Keeps what the user can really ask for: the proofs that the server can check now, and the
 * targets that keep at least one of them. The dialog never offers a proof that would fail with
 * PROOF_UNAVAILABLE, such as `totp` without the MFA modules.
 *
 * @param {Array<{name: string, durationSeconds: number, proofs: Array<{type: string, available: boolean}>}>} targets
 *        the field `sudo.targets` of the API
 * @returns {Array<{name: string, durationSeconds: number, proofs: string[]}>} a new list
 */
export const usableTargets = targets => (targets || [])
    .map(target => ({
        name: target.name,
        durationSeconds: target.durationSeconds,
        proofs: (target.proofs || []).filter(proof => proof.available).map(proof => proof.type)
    }))
    .filter(target => target.proofs.length > 0);
