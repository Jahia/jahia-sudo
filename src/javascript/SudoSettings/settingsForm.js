/*
 * The logic of the form of the settings, with no React: how the answer of the server becomes the
 * values of the fields, how the fields become the input of a save, and where an error goes.
 */

export const NUMBER_FIELDS = Object.freeze(['durationSeconds',
    'maxAttempts',
    'attemptWindowSeconds',
    'factorMinAgeSeconds']);
export const RULE_ATTRIBUTES = Object.freeze(['id', 'users', 'groups', 'target', 'proofs']);
const RULE_LIST_ATTRIBUTES = Object.freeze(['users', 'groups', 'proofs']);
/** The fields whose key the user may remove from the file when the file holds it with an empty value. */
const REMOVABLE_FIELDS = Object.freeze(['allowedIps', 'clientIpHeader', 'clientIpPosition']);
const REMOVABLE_RULE_ATTRIBUTES = Object.freeze(['users', 'groups']);
/** The code of a key that the file holds with an empty value, which the module refuses. */
export const EMPTY_IN_FILE = 'EMPTY_IN_FILE';

/** The fields of the page in their order on the screen; the rules come after the general fields. */
const FIELDS_BEFORE_RULES = Object.freeze(['enabled', ...NUMBER_FIELDS]);
const FIELDS_AFTER_RULES = Object.freeze(['rootLogin',
    'allowedIps',
    'clientIpHeader',
    'clientIpPosition',
    'trustContainerAddress',
    'notifyOnConfigChange']);

/** The key of the configuration file for each field of the page. */
export const CONFIG_KEYS = Object.freeze({
    enabled: 'enabled',
    durationSeconds: 'elevation.durationSeconds',
    maxAttempts: 'elevation.maxAttempts',
    attemptWindowSeconds: 'elevation.attemptWindowSeconds',
    factorMinAgeSeconds: 'proof.factorMinAgeSeconds',
    rootLogin: 'rootLogin',
    allowedIps: 'rootLogin.allowedIps',
    clientIpHeader: 'rootLogin.clientIpHeader',
    clientIpPosition: 'rootLogin.clientIpPosition',
    trustContainerAddress: 'rootLogin.trustContainerAddress',
    notifyOnConfigChange: 'notification.configChange'
});
const FIELD_BY_CONFIG_KEY = Object.freeze(Object.fromEntries(
    Object.entries(CONFIG_KEYS).map(([field, key]) => [key, field])));

export const NOT_A_NUMBER = 'NOT_A_NUMBER';
const WHOLE_NUMBER = /^-?\d{1,10}$/;
const LIST_SEPARATOR = /[,\n]/;
const ID_PREFIX = 'jahia-sudo-settings';

let lastRuleKey = 0;

/** @returns {string} a key that no other rule of the page has, for React and for the ids */
export const newRuleKey = () => {
    lastRuleKey += 1;
    return `rule${lastRuleKey}`;
};

export const joinList = list => (list || []).join(', ');

/** The three ways to write the last address of a header. */
const LAST_POSITIONS = Object.freeze(['', 'last', '1']);

/**
 * @returns {{key: string, header?: string, count?: string}} the address that the allowed addresses of
 *          root are compared with after a save of the form, as the module reads it: the peer, the
 *          address of the container, or an address at its place in the named header
 */
export const comparedAddress = form => {
    const header = form.clientIpHeader.trim();
    if (header === '') {
        return {key: form.trustContainerAddress ? 'container' : 'peer'};
    }

    const position = form.clientIpPosition.trim().toLowerCase();
    if (position === 'first') {
        return {key: 'first', header};
    }

    return LAST_POSITIONS.includes(position) ? {key: 'last', header} : {key: 'fromTheEnd', header, count: position};
};

export const splitList = text => String(text || '').split(LIST_SEPARATOR)
    .map(item => item.trim())
    .filter(item => item.length > 0);

const ruleFromServer = rule => ({
    key: newRuleKey(),
    sourceId: rule.id,
    id: rule.id,
    users: joinList(rule.users),
    groups: joinList(rule.groups),
    target: rule.target || '',
    proofs: joinList(rule.proofs)
});

/** A number that the file holds and that is not a number comes as null: the field shows it empty. */
const numberText = value => (value === null || value === undefined ? '' : String(value));

/**
 * @returns {object} the values of the fields, from the answer of the server. The page never shows
 * another value than the one of the file: an empty mode stays empty, it never becomes allow.
 */
export const formFromSettings = settings => ({
    enabled: Boolean(settings.enabled),
    durationSeconds: numberText(settings.durationSeconds),
    maxAttempts: numberText(settings.maxAttempts),
    attemptWindowSeconds: numberText(settings.attemptWindowSeconds),
    factorMinAgeSeconds: numberText(settings.factorMinAgeSeconds),
    rules: (settings.rules || []).map(ruleFromServer),
    rootLogin: typeof settings.rootLogin === 'string' ? settings.rootLogin : 'allow',
    allowedIps: joinList(settings.allowedIps),
    clientIpHeader: settings.clientIpHeader || '',
    clientIpPosition: settings.clientIpPosition || '',
    trustContainerAddress: Boolean(settings.trustContainerAddress),
    notifyOnConfigChange: Boolean(settings.notifyOnConfigChange)
});

/** A new rule starts with explicit values: the root account and the password. */
export const emptyRule = () => ({key: newRuleKey(), sourceId: null, id: '', users: '', groups: '', target: 'root',
    proofs: 'password'});

const ruleToInput = rule => ({
    id: rule.id.trim(),
    users: splitList(rule.users),
    groups: splitList(rule.groups),
    target: rule.target.trim(),
    proofs: splitList(rule.proofs)
});

/** @returns {object} the input of a save; call it only when checkForm finds no error */
export const formToInput = form => ({
    enabled: form.enabled,
    durationSeconds: Number.parseInt(form.durationSeconds, 10),
    maxAttempts: Number.parseInt(form.maxAttempts, 10),
    attemptWindowSeconds: Number.parseInt(form.attemptWindowSeconds, 10),
    factorMinAgeSeconds: Number.parseInt(form.factorMinAgeSeconds, 10),
    rules: form.rules.map(ruleToInput),
    rootLogin: form.rootLogin,
    allowedIps: splitList(form.allowedIps),
    clientIpHeader: form.clientIpHeader.trim(),
    clientIpPosition: form.clientIpPosition.trim(),
    trustContainerAddress: form.trustContainerAddress,
    notifyOnConfigChange: form.notifyOnConfigChange
});

const comparable = form => JSON.stringify({
    ...form,
    rules: form.rules.map(rule => RULE_ATTRIBUTES.map(attribute => (RULE_LIST_ATTRIBUTES.includes(attribute) ?
        splitList(rule[attribute]) : rule[attribute].trim())))
});

/** @returns {boolean} true if a field differs from the values that the server gave */
export const isFormChanged = (form, initial) => Boolean(form && initial) && comparable(form) !== comparable(initial);

/**
 * The only check of the page: a number field holds a whole number, else the server could not
 * even read the request. The server checks everything else, with the code that reads the file.
 *
 * @returns {object} the errors by field name; empty when the form can be sent
 */
export const checkForm = form => Object.fromEntries(NUMBER_FIELDS
    .filter(field => !WHOLE_NUMBER.test(form[field].trim()))
    .map(field => [field, [{code: NOT_A_NUMBER, message: ''}]]));

/** @returns {string} the name of the field of the page for a field of an answer of a save */
export const fieldOfError = serverField => FIELD_BY_CONFIG_KEY[serverField] || serverField;

/** @returns {object} the errors of an answer of a save, by field name */
export const errorsFromServer = fieldErrors => (fieldErrors || []).reduce((errors, error) => {
    const field = fieldOfError(error.field);
    return {...errors, [field]: [...(errors[field] || []), {code: error.code, message: error.message}]};
}, {});

export const ruleField = (index, attribute) => `rules.${index}.${attribute}`;

/** @returns {string[]} every field of the form, in the order of the screen */
export const fieldOrder = form => [
    ...FIELDS_BEFORE_RULES,
    ...form.rules.flatMap((rule, index) => RULE_ATTRIBUTES.map(attribute => ruleField(index, attribute))),
    ...FIELDS_AFTER_RULES
];

/** @returns {string|null} the first field with an error, in the order of the screen */
export const firstInvalidField = (form, errors) => fieldOrder(form).find(field => errors[field]) || null;

/** @returns {string} the id of the element of a field */
export const fieldId = (form, field) => {
    const match = /^rules\.(\d+)\.(\w+)$/.exec(field);
    if (match) {
        const rule = form.rules[Number(match[1])];
        return `${ID_PREFIX}-${rule ? rule.key : 'missing'}-${match[2]}`;
    }

    return `${ID_PREFIX}-${field}`;
};

/** @returns {object} the errors without the ones of the field that changed; a rule change drops every rule error */
export const withoutErrorsOf = (errors, field) => Object.fromEntries(Object.entries(errors)
    .filter(([name]) => name !== field));

export const withoutRuleErrors = errors => Object.fromEntries(Object.entries(errors)
    .filter(([name]) => !name.startsWith('rules.')));

/** @returns {boolean} true if the field of a warning of the module is about a rule: rule.<id>.<attribute> */
export const isRuleKey = key => /^rule\.[^.]+\.\w+$/.test(key);

/** @returns {string|null} the field of the page for a key of the file; null when the page does not show it */
const fieldOfKey = (form, key) => {
    if (isRuleKey(key)) {
        const [, id, attribute] = key.split('.');
        const index = form.rules.findIndex(rule => rule.sourceId === id);
        return index < 0 || !RULE_ATTRIBUTES.includes(attribute) ? null : ruleField(index, attribute);
    }

    return FIELD_BY_CONFIG_KEY[key] || null;
};

/** @returns {string|null} the key of the file of a field of the page, as the server read it */
export const configKeyOf = (form, field) => {
    const match = /^rules\.(\d+)\.(\w+)$/.exec(field);
    if (match) {
        const rule = form.rules[Number(match[1])];
        return rule && rule.sourceId ? `rule.${rule.sourceId}.${match[2]}` : null;
    }

    return CONFIG_KEYS[field] || null;
};

/** @returns {boolean} true if the user may remove the key of this field from the file */
export const isRemovableField = field => {
    const match = /^rules\.\d+\.(\w+)$/.exec(field);
    return match ? REMOVABLE_RULE_ATTRIBUTES.includes(match[1]) : REMOVABLE_FIELDS.includes(field);
};

const addError = (errors, field, error) => (field ? {...errors, [field]: [...(errors[field] || []), error]} : errors);

/**
 * @returns {object} the errors to show when the page opens, by field: each value of the file that
 * the module refuses, with the words of the module, and each key that the file holds empty
 */
export const errorsFromSettings = (settings, form) => {
    const addWarning = (errors, warning) => {
        const error = {code: warning.code, message: warning.message};
        return addError(errors, fieldOfKey(form, warning.field), error);
    };

    const addEmptyKey = (errors, key) => addError(errors, fieldOfKey(form, key), {code: EMPTY_IN_FILE, message: ''});
    const fromWarnings = (settings.warnings || []).filter(warning => !warning.advisory).reduce(addWarning, {});
    return (settings.emptyKeys || []).reduce(addEmptyKey, fromWarnings);
};
