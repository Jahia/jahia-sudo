import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import {fieldId, fieldOrder} from './settingsForm';
import {errorText} from './settingsText';
import styles from './settings.module.scss';

const fieldLabel = (t, form, field) => {
    const match = /^rules\.(\d+)\.(\w+)$/.exec(field);
    if (match) {
        const index = Number(match[1]);
        const rule = form.rules[index];
        const name = (rule && rule.id.trim()) || t('settings.rules.unnamed');
        return t('settings.summary.ruleField', {number: index + 1, name,
            attribute: t(`settings.rules.${match[2]}.label`)});
    }

    return t(`settings.fields.${field}`, {defaultValue: field});
};

/**
 * The list of the fields that the save refused, at the top of the form. Each line is a link that
 * moves the focus to its field. The list is announced when it appears.
 */
const ErrorSummary = ({form, errors}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const fields = fieldOrder(form).filter(field => errors[field]);
    const others = Object.keys(errors).filter(field => !fields.includes(field));
    if (fields.length === 0 && others.length === 0) {
        return null;
    }

    const focus = (event, field) => {
        event.preventDefault();
        const element = document.getElementById(fieldId(form, field));
        if (element) {
            element.focus();
        }
    };

    return (
        <div role="alert" className={`${styles.message} ${styles.problem}`} data-sel-role="jahia-sudo-settings-error-summary">
            <Typography component="p" variant="body" weight="bold" className={styles.messageText}>
                {t('settings.summary.title', {count: fields.length + others.length})}
            </Typography>
            <ul className={styles.list}>
                {fields.map(field => (
                    <li key={field}>
                        <a href={`#${fieldId(form, field)}`} className={styles.link} onClick={event => focus(event, field)}>
                            {t('settings.summary.line', {field: fieldLabel(t, form, field),
                                text: errorText(t, errors[field][0])})}
                        </a>
                    </li>
                ))}
                {others.map(field => (
                    <li key={field}>{t('settings.summary.line', {field, text: errorText(t, errors[field][0])})}</li>
                ))}
            </ul>
        </div>
    );
};

ErrorSummary.propTypes = {
    form: PropTypes.object.isRequired,
    errors: PropTypes.object.isRequired
};

export default ErrorSummary;
