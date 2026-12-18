import React, {useEffect, useRef} from 'react';
import {useTranslation} from 'react-i18next';
import {Button, Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import ConfirmDialog from './ConfirmDialog';
import ErrorSummary from './ErrorSummary';
import GeneralSection from './GeneralSection';
import NotificationsSection from './NotificationsSection';
import RootLoginSection from './RootLoginSection';
import RulesSection from './RulesSection';
import SaveMessage from './SaveMessage';
import WarningsPanel from './WarningsPanel';
import {fieldId, ruleField} from './settingsForm';
import {isAccessDenied, MESSAGE, useSettingsForm} from './useSettingsForm';
import {useLeavePrompt} from './useLeavePrompt';
import styles from './settings.module.scss';

const SAVE_ID = 'jahia-sudo-settings-save';
const NOTICE_ID = 'jahia-sudo-settings-save-notice';

const focusElement = id => {
    const element = id && document.getElementById(id);
    if (element) {
        element.focus();
    }
};

/** The page of the settings of the module, in the server administration. */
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
                <div className={styles.page}>
                    <Typography component="h1" className={styles.title}>{t('settings.title')}</Typography>
                    <Typography component="p" role="alert" className={styles.problem} data-sel-role="jahia-sudo-settings-load-error">
                        {t(key)}
                    </Typography>
                </div>
            );
        }

        return (
            <div className={styles.page} aria-busy="true">
                <Typography component="h1" className={styles.title}>{t('settings.title')}</Typography>
                <Typography component="p" role="status">{t('settings.load.loading')}</Typography>
            </div>
        );
    }

    const bind = field => ({
        id: fieldId(form, field),
        value: form[field],
        errors: errors[field],
        onChange: value => state.setField(field, value)
    });
    const bindRule = (index, attribute) => ({
        id: fieldId(form, ruleField(index, attribute)),
        value: form.rules[index][attribute],
        errors: errors[ruleField(index, attribute)],
        onChange: value => state.setRuleField(index, attribute, value)
    });

    return (
        <div className={styles.page} data-sel-role="jahia-sudo-settings">
            <Typography component="h1" className={styles.title}>{t('settings.title')}</Typography>
            <Typography component="p" className={styles.paragraph}>{t('settings.intro')}</Typography>
            <WarningsPanel warnings={server.warnings} isFileBacked={server.fileBacked}/>
            <SaveMessage ref={messageRef} message={message} onReloadSettings={state.reloadLatest}/>
            {message && message.type === MESSAGE.INVALID && <ErrorSummary form={form} errors={errors}/>}
            <form noValidate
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
                <div className={styles.actions}>
                    <Typography component="p" id={NOTICE_ID} className={styles.notice}>
                        {t('settings.saveNotice')}
                    </Typography>
                    <Button id={SAVE_ID}
                            type="submit"
                            className={styles.button}
                            data-sel-role={SAVE_ID}
                            variant="default"
                            color="accent"
                            aria-describedby={NOTICE_ID}
                            isDisabled={!state.isChanged || state.isSaving}
                            label={state.isSaving ? t('settings.actions.saving') : t('settings.actions.save')}
                            onClick={event => {
                                event.preventDefault();
                                state.save();
                            }}/>
                    <Button className={styles.button}
                            data-sel-role="jahia-sudo-settings-discard"
                            variant="outlined"
                            isDisabled={!state.isChanged || state.isSaving}
                            label={t('settings.actions.discard')}
                            onClick={state.discard}/>
                </div>
            </form>
            <ConfirmDialog kind={state.confirmation} onConfirm={state.confirm} onCancel={state.cancelConfirmation}/>
            <ConfirmDialog kind={leavePrompt.isAsking ? 'leave' : null}
                           onConfirm={leavePrompt.leave}
                           onCancel={leavePrompt.stay}/>
        </div>
    );
};

export default SettingsPage;
