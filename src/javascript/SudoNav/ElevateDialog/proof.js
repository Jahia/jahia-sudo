import {PROOF_PASSWORD} from '../sudo.constants';

const PROOF_TOTP = 'totp';
const PROOFS_WITH_TEXTS = Object.freeze([PROOF_PASSWORD, PROOF_TOTP]);

/**
 * @param {string} type a type of proof
 * @param {'choice'|'label'|'hint'} part the text to show
 * @returns {string} the key of the text; a type that the module does not know gets a generic text
 */
export const proofTextKey = (type, part) => {
    const known = PROOFS_WITH_TEXTS.includes(type) ? type : 'other';
    return `elevate.proof.${known}.${part}`;
};

/**
 * What the field of a proof tells the browser. A password field lets a password manager fill the
 * user's own password; a code field asks a phone for digits and lets it offer a received code.
 *
 * @param {string} type a type of proof
 * @returns {object} the attributes of the input
 */
export const proofInputProps = type => {
    if (type === PROOF_PASSWORD) {
        return {type: 'password', autoComplete: 'current-password'};
    }

    if (type === PROOF_TOTP) {
        return {type: 'text', autoComplete: 'one-time-code', inputMode: 'numeric'};
    }

    return {type: 'password', autoComplete: 'off'};
};
