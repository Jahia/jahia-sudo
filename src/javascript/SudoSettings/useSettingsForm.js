import {useCallback, useEffect, useRef, useState} from 'react';
import {useMutation, useQuery} from '@apollo/client';
import {SaveSettingsMutation, SettingsQuery} from './settings.gql';
import {
    checkForm,
    emptyRule,
    errorsFromServer,
    errorsFromSettings,
    firstInvalidField,
    formFromSettings,
    formToInput,
    isFormChanged,
    ruleField,
    withoutErrorsOf,
    withoutRuleErrors
} from './settingsForm';

/** The message of the page after a save, or after a refusal. */
export const MESSAGE = Object.freeze({
    SAVED: 'saved',
    UNCHANGED: 'unchanged',
    INVALID: 'invalid',
    CONFLICT: 'conflict',
    FAILED: 'failed',
    ERROR: 'error',
    ACCESS_LOST: 'accessLost',
    RELOADED: 'reloaded'
});

const DENIED = /denied/i;

/** @returns {boolean} true if the server refused the request for a lack of permission */
export const isAccessDenied = error => Boolean(error) && (DENIED.test(error.message || '') ||
    (error.graphQLErrors || []).some(item => DENIED.test(item.message || '')));

const readSettings = data => (data && data.sudo && data.sudo.settings) || null;

/**
 * The state of the page of the settings: the values that the server gave, the values of the
 * fields, the errors, the message, and the risky changes to confirm.
 */
export const useSettingsForm = () => {
    const {data, error, loading, refetch} = useQuery(SettingsQuery, {fetchPolicy: 'network-only'});
    const [runSave] = useMutation(SaveSettingsMutation, {fetchPolicy: 'no-cache'});
    const [server, setServer] = useState(null);
    const [initial, setInitial] = useState(null);
    const [form, setForm] = useState(null);
    const [errors, setErrors] = useState({});
    const [message, setMessage] = useState(null);
    const [toConfirm, setToConfirm] = useState([]);
    const [isSaving, setSaving] = useState(false);
    const [focusRequest, setFocusRequest] = useState(null);
    const [removeKeys, setRemoveKeys] = useState([]);
    const confirmed = useRef(new Set());

    const apply = useCallback(settings => {
        const values = formFromSettings(settings);
        confirmed.current.clear();
        setServer(settings);
        setInitial(values);
        setForm(values);
        setRemoveKeys([]);
        // Each value of the file that the module refuses shows on its field at once.
        setErrors(errorsFromSettings(settings, values));
    }, []);

    useEffect(() => {
        const settings = readSettings(data);
        if (settings && !server) {
            apply(settings);
        }
    }, [data, server, apply]);

    /** Reads the settings again; a refusal means that the user lost the permission. */
    const reload = useCallback(async () => {
        try {
            const result = await refetch();
            const settings = readSettings(result.data);
            if (!settings) {
                throw new Error('no settings');
            }

            apply(settings);
            return true;
        } catch (reloadError) {
            setMessage({type: isAccessDenied(reloadError) ? MESSAGE.ACCESS_LOST : MESSAGE.ERROR});
            return false;
        }
    }, [refetch, apply]);

    /** After a conflict: the values of the server replace the changes of the user. */
    const reloadLatest = useCallback(async () => {
        if (await reload()) {
            setMessage({type: MESSAGE.RELOADED});
        }
    }, [reload]);

    const showErrors = useCallback((values, found) => {
        setErrors(found);
        setMessage({type: MESSAGE.INVALID});
        setFocusRequest({field: firstInvalidField(values, found)});
    }, []);

    const handleResult = useCallback(async result => {
        switch (result.status) {
            case 'SAVED':
            case 'UNCHANGED':
                confirmed.current.clear();
                if (await reload()) {
                    setMessage({type: result.status === 'SAVED' ? MESSAGE.SAVED : MESSAGE.UNCHANGED,
                        warnings: result.warnings});
                }

                return;
            case 'INVALID':
                showErrors(form, errorsFromServer(result.fieldErrors));
                return;
            case 'CONFIRMATION_REQUIRED':
                setToConfirm(result.confirmations.filter(item => !confirmed.current.has(item)));
                return;
            case 'CONFLICT':
                setMessage({type: MESSAGE.CONFLICT});
                return;
            default:
                setMessage({type: MESSAGE.FAILED});
        }
    }, [form, reload, showErrors]);

    const save = useCallback(async () => {
        const found = checkForm(form);
        if (Object.keys(found).length > 0) {
            showErrors(form, found);
            return;
        }

        setSaving(true);
        setMessage(null);
        try {
            const {data: answer} = await runSave({variables: {
                settings: formToInput(form),
                revision: server.revision,
                confirmRootLoginDeny: confirmed.current.has('ROOT_LOGIN_DENY'),
                confirmNoRule: confirmed.current.has('NO_RULE'),
                confirmClientAddress: confirmed.current.has('CLIENT_ADDRESS'),
                removeKeys
            }});
            await handleResult(answer.sudo.saveSettings);
        } catch (saveError) {
            setMessage({type: isAccessDenied(saveError) ? MESSAGE.ACCESS_LOST : MESSAGE.ERROR});
        } finally {
            setSaving(false);
        }
    }, [form, server, removeKeys, runSave, handleResult, showErrors]);

    /**
     * The user confirmed the first risky change: ask the next one, or save. A confirmation covers
     * the values that the user saw: any edit, or new values of the server, forgets it.
     */
    const confirm = useCallback(() => {
        confirmed.current.add(toConfirm[0]);
        const rest = toConfirm.slice(1);
        setToConfirm(rest);
        if (rest.length === 0) {
            save();
        }
    }, [toConfirm, save]);

    const cancelConfirmation = useCallback(() => {
        confirmed.current.clear();
        setToConfirm([]);
        setFocusRequest({field: 'save'});
    }, []);

    const setField = useCallback((field, value) => {
        confirmed.current.clear();
        setForm(previous => ({...previous, [field]: value}));
        setErrors(previous => withoutErrorsOf(previous, field));
    }, []);

    /** The user chose to remove, or to keep, a key that the file holds with an empty value. */
    const setRemoveKey = useCallback((field, key, isRemoved) => {
        confirmed.current.clear();
        setRemoveKeys(previous => (isRemoved ? [...previous.filter(item => item !== key), key] :
            previous.filter(item => item !== key)));
        setErrors(previous => withoutErrorsOf(previous, field));
    }, []);

    const setRuleField = useCallback((index, attribute, value) => {
        confirmed.current.clear();
        setForm(previous => ({...previous, rules: previous.rules.map((rule, position) => (position === index ?
            {...rule, [attribute]: value} : rule))}));
        setErrors(previous => withoutErrorsOf(previous, ruleField(index, attribute)));
    }, []);

    /** @returns {string} the key of the new rule */
    const addRule = useCallback(() => {
        confirmed.current.clear();
        const rule = emptyRule();
        setForm(previous => ({...previous, rules: [...previous.rules, rule]}));
        setErrors(withoutRuleErrors);
        return rule.key;
    }, []);

    const removeRule = useCallback(index => {
        confirmed.current.clear();
        setForm(previous => ({...previous, rules: previous.rules.filter((rule, position) => position !== index)}));
        setErrors(withoutRuleErrors);
    }, []);

    const discard = useCallback(() => {
        confirmed.current.clear();
        setForm(initial);
        setRemoveKeys([]);
        setErrors(server ? errorsFromSettings(server, initial) : {});
        setMessage(null);
    }, [initial, server]);

    return {
        loading,
        loadError: server ? null : error,
        server,
        form,
        errors,
        message,
        isSaving,
        isChanged: isFormChanged(form, initial) || removeKeys.length > 0,
        removeKeys,
        confirmation: toConfirm[0] || null,
        focusRequest,
        save,
        confirm,
        cancelConfirmation,
        reloadLatest,
        discard,
        setField,
        setRuleField,
        setRemoveKey,
        addRule,
        removeRule
    };
};
