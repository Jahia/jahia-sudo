import React, {useEffect, useRef} from 'react';
import {useTranslation} from 'react-i18next';
import {Button, Paper, Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import ConfirmDialog from './ConfirmDialog';
import ErrorSummary from './ErrorSummary';
import GeneralSection from './GeneralSection';
import NotificationsSection from './NotificationsSection';
import RootLoginSection from './RootLoginSection';
import RulesSection from './RulesSection';
import SaveMessage from './SaveMessage';
import SettingsLayout from './SettingsLayout';
import WarningsPanel from './WarningsPanel';
import {configKeyOf, fieldId, isRemovableField, ruleField} from './settingsForm';
import {comparedAddressText} from './settingsText';
import {isAccessDenied, MESSAGE, useSettingsForm} from './useSettingsForm';
import {useLeavePrompt} from './useLeavePrompt';
import styles from './settings.module.scss';

const SAVE_ID = 'jahia-sudo-settings-save';
const NOTICE_ID = 'jahia-sudo-settings-save-notice';
const FORM_ID = 'jahia-sudo-settings-form';

const focusElement = id => {
    const element = id && document.getElementById(id);
    if (element) {
        element.focus();
    }
};

/**
 * The page of the settings of the module, in the group Users and Roles of the server
 * administration. The header holds the title and the actions; each section is a panel.
 */
const SettingsPage = () => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const state = useSettingsForm();
    const {form, errors, message, server} = state;
    const leavePrompt = useLeavePrompt(state.isChanged);
    const messageRef = useRef(null);

    const handledFocus = useRef(null);
    useEffect(() => {
        // The fields are frozen while a save runs: the focus moves once they are back.
        const request = state.focusRequest;
        if (request && form && !state.isSaving && handledFocus.current !== request) {
            handledFocus.current = request;
            focusElement(request.field === 'save' ? SAVE_ID : fieldId(form, request.field));
        }
        // Only a new request moves the focus, not each change of the form.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [state.focusRequest, state.isSaving]);

    useEffect(() => {
        if (message && message.type !== MESSAGE.INVALID && messageRef.current) {
            messageRef.current.focus();
        }
    }, [message]);

    if (!form) {
        if (state.loadError) {
            const key = isAccessDenied(state.loadError) ? 'settings.load.denied' : 'settings.load.failed';
            return (
                <SettingsLayout title={t('settings.title')}>
                    <Typography component="p" variant="body" role="alert" className={`${styles.message} ${styles.problem}`} data-sel-role="jahia-sudo-settings-load-error">
                        {t(key)}
                    </Typography>
                </SettingsLayout>
            );
        }

        return (
            <SettingsLayout isBusy title={t('settings.title')}>
                <Typography component="p" variant="body" role="status">{t('settings.load.loading')}</Typography>
            </SettingsLayout>
        );
    }

    // A key that the file holds empty, and that the page may remove: the user chooses it on purpose.
    const removalOf = (field, attribute) => {
        const key = configKeyOf(form, field);
        if (!key || !isRemovableField(field) || !(server.emptyKeys || []).includes(key)) {
            return undefined;
        }

        return {
            isChecked: state.removeKeys.includes(key),
            label: t('settings.removeKey', {key, value: t(`settings.defaults.${attribute}`)}),
            onChange: isRemoved => state.setRemoveKey(field, key, isRemoved)
        };
    };

    const bind = field => ({
        id: fieldId(form, field),
        value: form[field],
        errors: errors[field],
        removal: removalOf(field, field),
        onChange: value => state.setField(field, value)
    });
    const bindRule = (index, attribute) => ({
        id: fieldId(form, ruleField(index, attribute)),
        value: form.rules[index][attribute],
        errors: errors[ruleField(index, attribute)],
        removal: removalOf(ruleField(index, attribute), attribute),
        onChange: value => state.setRuleField(index, attribute, value)
    });

    // The main actions of the header. The save button belongs to the form through its attribute
    // form, so that Enter in a field saves too.
    const actions = (
        <>
            <Button className={styles.button}
                    data-sel-role="jahia-sudo-settings-discard"
                    variant="outlined"
                    size="big"
                    isDisabled={!state.isChanged || state.isSaving}
                    label={t('settings.actions.discard')}
                    onClick={state.discard}/>
            <Button id={SAVE_ID}
                    type="submit"
                    form={FORM_ID}
                    className={`${styles.button} ${styles.primary}`}
                    data-sel-role={SAVE_ID}
                    variant="default"
                    color="accent"
                    size="big"
                    aria-describedby={NOTICE_ID}
                    isDisabled={!state.isChanged || state.isSaving}
                    label={state.isSaving ? t('settings.actions.saving') : t('settings.actions.save')}
                    onClick={event => {
                        event.preventDefault();
                        state.save();
                    }}/>
        </>
    );

    return (
        <SettingsLayout title={t('settings.title')} actions={actions} selRole="jahia-sudo-settings">
            <Paper className={styles.panel}>
                <Typography component="p" variant="body" className={styles.text}>{t('settings.intro')}</Typography>
                <Typography component="p" variant="body" weight="bold" id={NOTICE_ID} className={styles.text}>
                    {t('settings.saveNotice')}
                </Typography>
            </Paper>
            <WarningsPanel warnings={server.warnings}
                           isFileBacked={server.fileBacked}
                           clusterState={server.clusterState}
                           rootLoginState={server.rootLoginWhileUnavailable}/>
            <SaveMessage ref={messageRef} message={message} onReloadSettings={state.reloadLatest}/>
            {message && message.type === MESSAGE.INVALID && <ErrorSummary form={form} errors={errors}/>}
            <form noValidate
                  id={FORM_ID}
                  onSubmit={event => {
                      event.preventDefault();
                      if (state.isChanged && !state.isSaving) {
                          state.save();
                      }
                  }}
            >
                {/* Frozen while a save runs: the answer of the server replaces the values of the fields. */}
                <fieldset disabled={state.isSaving} className={styles.frame} aria-busy={state.isSaving ? 'true' : undefined}>
                    <legend className={styles.visuallyHidden}>{t('settings.title')}</legend>
                    <GeneralSection bind={bind}/>
                    <RulesSection rules={form.rules}
                                  bindRule={bindRule}
                                  onAdd={state.addRule}
                                  onRemove={state.removeRule}/>
                    <RootLoginSection bind={bind}/>
                    <NotificationsSection bind={bind} notificationStatus={server.notificationStatus}/>
                </fieldset>
            </form>
            <ConfirmDialog kind={state.confirmation}
                           values={state.confirmation === 'CLIENT_ADDRESS' ? {address: comparedAddressText(t, form)} : {}}
                           onConfirm={state.confirm}
                           onCancel={state.cancelConfirmation}/>
            <ConfirmDialog kind={leavePrompt.isAsking ? 'leave' : null}
                           onConfirm={leavePrompt.leave}
                           onCancel={leavePrompt.stay}/>
        </SettingsLayout>
    );
};

export default SettingsPage;
