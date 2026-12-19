import {describe, it, expect} from 'vitest';
import {
    checkForm,
    comparedAddress,
    configKeyOf,
    emptyRule,
    errorsFromServer,
    errorsFromSettings,
    fieldId,
    fieldOrder,
    firstInvalidField,
    formFromSettings,
    formToInput,
    isFormChanged,
    isRuleKey,
    NOT_A_NUMBER,
    splitList,
    withoutErrorsOf,
    withoutRuleErrors
} from './settingsForm';
import {SETTINGS} from '../testing/settings.fixture';

describe('the values of the form', () => {
    it('come from the answer of the server, with lists as text', () => {
        const form = formFromSettings(SETTINGS);

        expect(form.durationSeconds).toBe('900');
        expect(form.allowedIps).toBe('127.0.0.1, ::1');
        expect(form.rules[0]).toMatchObject({id: 'admins', users: 'alice, bob', groups: 'sudoers', target: 'root',
            proofs: 'password, totp'});
        expect(form.rules[0].key).toMatch(/^rule\d+$/);
    });

    it('become the input of a save, with lists split on commas and new lines', () => {
        const form = {...formFromSettings(SETTINGS), durationSeconds: ' 60 ', allowedIps: '10.0.0.1,\n 10.0.0.2 ,,'};

        const input = formToInput(form);

        expect(input.durationSeconds).toBe(60);
        expect(input.allowedIps).toEqual(['10.0.0.1', '10.0.0.2']);
        expect(input.rules).toEqual([{id: 'admins', users: ['alice', 'bob'], groups: ['sudoers'], target: 'root',
            proofs: ['password', 'totp']}]);
        expect(input).not.toHaveProperty('revision');
    });

    it('count as changed only when a value differs, not when spaces around a list item do', () => {
        const initial = formFromSettings(SETTINGS);

        expect(isFormChanged(initial, initial)).toBe(false);
        expect(isFormChanged({...initial, rules: [{...initial.rules[0], users: 'alice ,bob'}]}, initial)).toBe(false);
        expect(isFormChanged({...initial, maxAttempts: '4'}, initial)).toBe(true);
        expect(isFormChanged({...initial, rules: []}, initial)).toBe(true);
        expect(isFormChanged(null, initial)).toBe(false);
    });

    it('never show another value than the one of the file: an unusable mode or number shows empty', () => {
        const form = formFromSettings({...SETTINGS, rootLogin: '', durationSeconds: null});

        expect(form.rootLogin).toBe('');
        expect(form.durationSeconds).toBe('');
    });

    it('start a new rule with explicit values: root, and the password', () => {
        expect(emptyRule()).toMatchObject({id: '', users: '', groups: '', target: 'root', proofs: 'password'});
    });

    it('splits a list and drops the empty items', () => {
        expect(splitList(' a, ,b\nc ')).toEqual(['a', 'b', 'c']);
        expect(splitList('')).toEqual([]);
        expect(splitList(undefined)).toEqual([]);
    });
});

describe('the check of the page', () => {
    it('refuses a number field that is not a whole number, and only that', () => {
        const form = {...formFromSettings(SETTINGS), durationSeconds: '1.5', maxAttempts: '', attemptWindowSeconds: '-1'};

        expect(Object.keys(checkForm(form))).toEqual(['durationSeconds', 'maxAttempts']);
        expect(checkForm(form).durationSeconds[0].code).toBe(NOT_A_NUMBER);
        expect(checkForm(formFromSettings(SETTINGS))).toEqual({});
    });
});

describe('the errors of a save', () => {
    it('go to the field of the page for a key of the file, and stay as they are for a rule', () => {
        const errors = errorsFromServer([
            {field: 'elevation.durationSeconds', code: 'OUT_OF_RANGE', message: 'too long'},
            {field: 'rules.0.users', code: 'INVALID_USER', message: 'x|y'},
            {field: 'rules.0.users', code: 'NO_PRINCIPAL', message: 'none'}
        ]);

        expect(Object.keys(errors)).toEqual(['durationSeconds', 'rules.0.users']);
        expect(errors['rules.0.users'].map(error => error.code)).toEqual(['INVALID_USER', 'NO_PRINCIPAL']);
    });

    it('name the first invalid field in the order of the screen', () => {
        const form = formFromSettings(SETTINGS);

        expect(firstInvalidField(form, {allowedIps: [{}], 'rules.0.groups': [{}]})).toBe('rules.0.groups');
        expect(firstInvalidField(form, {})).toBeNull();
        expect(fieldOrder(form)).toContain('rules.0.proofs');
    });

    it('find the element of each field', () => {
        const form = formFromSettings(SETTINGS);

        expect(fieldId(form, 'maxAttempts')).toBe('jahia-sudo-settings-maxAttempts');
        expect(fieldId(form, 'rules.0.users')).toBe(`jahia-sudo-settings-${form.rules[0].key}-users`);
    });

    it('go away for a field that changes, and all at once for the rules', () => {
        const errors = {maxAttempts: [{}], 'rules.0.id': [{}], 'rules.1.users': [{}]};

        expect(Object.keys(withoutErrorsOf(errors, 'maxAttempts'))).toEqual(['rules.0.id', 'rules.1.users']);
        expect(Object.keys(withoutRuleErrors(errors))).toEqual(['maxAttempts']);
    });

    it('show at the start each value that the module refuses, on its field, with the empty keys of the file', () => {
        const settings = {...SETTINGS, rules: [{...SETTINGS.rules[0], id: 'ops', target: ''}],
            warnings: [
                {field: 'rule.ops.target', code: 'INVALID_TARGET', message: 'empty target', advisory: false},
                {field: 'rootLogin', code: 'DENY_IGNORED', message: 'ignored', advisory: true},
                {field: 'elevation.durationSeconds', code: 'OUT_OF_RANGE', message: 'too long', advisory: false},
                {field: 'rule.gone.users', code: 'INVALID_USER', message: 'not on the page', advisory: false}
            ],
            emptyKeys: ['rule.ops.target', 'rootLogin.clientIpHeader']};
        const form = formFromSettings(settings);

        const errors = errorsFromSettings(settings, form);

        expect(Object.keys(errors).sort()).toEqual(['clientIpHeader', 'durationSeconds', 'rules.0.target']);
        expect(errors['rules.0.target'].map(error => error.code)).toEqual(['INVALID_TARGET', 'EMPTY_IN_FILE']);
        expect(errors.clientIpHeader.map(error => error.code)).toEqual(['EMPTY_IN_FILE']);
    });

    it('name the key of the file of a field, for a rule too', () => {
        const form = formFromSettings({...SETTINGS, rules: [{...SETTINGS.rules[0], id: 'ops'}]});

        expect(configKeyOf(form, 'clientIpHeader')).toBe('rootLogin.clientIpHeader');
        expect(configKeyOf(form, 'rules.0.groups')).toBe('rule.ops.groups');
    });

    it('tell the key of a rule from another key', () => {
        expect(isRuleKey('rule.admins.users')).toBe(true);
        expect(isRuleKey('rootLogin.allowedIps')).toBe(false);
    });
});

describe('the address that the allowed addresses of root are compared with after a save', () => {
    const form = values => ({...formFromSettings(SETTINGS), ...values});

    it('is the peer, or the address of the container when it is trusted, while no header is named', () => {
        expect(comparedAddress(form({clientIpHeader: ' '}))).toEqual({key: 'peer'});
        expect(comparedAddress(form({trustContainerAddress: true}))).toEqual({key: 'container'});
    });

    it('is the address at its place in the named header', () => {
        expect(comparedAddress(form({clientIpHeader: ' X-Real-IP '}))).toEqual({key: 'last', header: 'X-Real-IP'});
        expect(comparedAddress(form({clientIpHeader: 'X-Real-IP', clientIpPosition: ' 1 '})))
            .toEqual({key: 'last', header: 'X-Real-IP'});
        expect(comparedAddress(form({clientIpHeader: 'X-Real-IP', clientIpPosition: 'First'})))
            .toEqual({key: 'first', header: 'X-Real-IP'});
        expect(comparedAddress(form({clientIpHeader: 'X-Real-IP', clientIpPosition: '3'})))
            .toEqual({key: 'fromTheEnd', header: 'X-Real-IP', count: '3'});
    });
});
