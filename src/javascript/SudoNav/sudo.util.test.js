import {describe, it, expect} from 'vitest';
import {errorKeyFor, GENERIC_ERROR_KEY} from './sudo.errors';
import {usableTargets} from './sudo.targets';
import {minutesLeft, millisUntilTheNextMinute} from './sudo.time';
import en from '../../main/resources/javascript/locales/en.json';
import fr from '../../main/resources/javascript/locales/fr.json';

const CODES = ['PROOF_FAILED',
    'THROTTLED',
    'NOT_ALLOWED',
    'PROOF_UNAVAILABLE',
    'TARGET_UNAVAILABLE',
    'DISABLED',
    'ALREADY_ROOT',
    'NOT_SESSION_AUTHENTICATED',
    'CLUSTER_UNAVAILABLE',
    'ELEVATION_LIMIT'];

const keysOf = (object, prefix = '') => Object.entries(object).flatMap(([key, value]) => (
    typeof value === 'object' ? keysOf(value, `${prefix}${key}.`) : [`${prefix}${key}`]
));

describe('errorKeyFor', () => {
    it('gives a message of its own to each error code of the server', () => {
        CODES.forEach(code => {
            expect(errorKeyFor(code)).toBe(`errors.${code}`);
            expect(en.errors[code]).toBeTruthy();
        });
    });

    it('gives the generic message to an unknown or missing code', () => {
        expect(errorKeyFor('SOMETHING_NEW')).toBe(GENERIC_ERROR_KEY);
        expect(errorKeyFor(null)).toBe(GENERIC_ERROR_KEY);
        expect(errorKeyFor('toString')).toBe(GENERIC_ERROR_KEY);
    });
});

describe('usableTargets', () => {
    it('keeps the proofs that the server can check, in their order', () => {
        const targets = [{name: 'root', durationSeconds: 900, proofs: [
            {type: 'totp', available: true}, {type: 'password', available: true}
        ]}];

        expect(usableTargets(targets)).toEqual([{name: 'root', durationSeconds: 900, proofs: ['totp', 'password']}]);
    });

    it('does not offer a proof that the server cannot check, nor a target left with none', () => {
        const targets = [
            {name: 'root', durationSeconds: 900, proofs: [{type: 'totp', available: false}, {type: 'password', available: true}]},
            {name: 'deployer', durationSeconds: 900, proofs: [{type: 'totp', available: false}]}
        ];

        expect(usableTargets(targets)).toEqual([{name: 'root', durationSeconds: 900, proofs: ['password']}]);
    });

    it('gives nothing for a missing answer', () => {
        expect(usableTargets(undefined)).toEqual([]);
        expect(usableTargets([{name: 'root'}])).toEqual([]);
    });
});

describe('the remaining time', () => {
    it('counts a started minute as a minute, and nothing once the time is over', () => {
        expect(minutesLeft(900000)).toBe(15);
        expect(minutesLeft(899999)).toBe(15);
        expect(minutesLeft(60001)).toBe(2);
        expect(minutesLeft(1)).toBe(1);
        expect(minutesLeft(0)).toBe(0);
        expect(minutesLeft(-5)).toBe(0);
    });

    it('waits until the number of minutes changes, and not more', () => {
        expect(millisUntilTheNextMinute(900000)).toBe(60000);
        expect(millisUntilTheNextMinute(61000)).toBe(1000);
        expect(millisUntilTheNextMinute(30000)).toBe(30000);
    });
});

describe('the languages', () => {
    it('has every English text in French too', () => {
        expect(keysOf(fr).sort()).toEqual(keysOf(en).sort());
    });

    // The app shell of Jahia runs i18next with compatibilityJSON v3: its plurals are key and
    // key_plural. The tests run a newer i18next, with key_one and key_other. Each plural has both.
    it.each([['en', en], ['fr', fr]])('gives each plural in both formats of i18next (%s)', (language, texts) => {
        const keys = keysOf(texts);
        const plurals = keys.filter(key => key.endsWith('_one')).map(key => key.slice(0, -'_one'.length));
        expect(plurals.length).toBeGreaterThan(0);
        const get = key => key.split('.').reduce((node, part) => node[part], texts);
        plurals.forEach(base => {
            expect(get(base), `${base} (v3, one)`).toBe(get(`${base}_one`));
            expect(get(`${base}_plural`), `${base}_plural (v3, other)`).toBe(get(`${base}_other`));
        });
    });
});
