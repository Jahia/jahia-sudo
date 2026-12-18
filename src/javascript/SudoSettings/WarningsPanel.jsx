import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import {errorText, keyLabel} from './settingsText';
import {isRuleKey} from './settingsForm';
import styles from './settings.module.scss';

const warningKeyLabel = (t, key) => {
    if (isRuleKey(key)) {
        const [, id, attribute] = key.split('.');
        return t('settings.warnings.ruleKey', {id, attribute: t(`settings.rules.${attribute}.label`,
            {defaultValue: attribute})});
    }

    return keyLabel(t, key);
};

/**
 * What the module says about the configuration that it reads now: the warnings that sudo:status
 * shows, and a configuration that no file holds. Each line starts with the word "Warning", so
 * that the colour is never the only sign.
 */
const WarningsPanel = ({warnings, isFileBacked}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    if (warnings.length === 0 && isFileBacked) {
        return null;
    }

    return (
        <section aria-labelledby="jahia-sudo-settings-warnings-title"
                 className={styles.warningPanel}
                 data-sel-role="jahia-sudo-settings-warnings"
        >
            <Typography component="h2" variant="heading" weight="bold" id="jahia-sudo-settings-warnings-title" className={styles.sectionTitle}>
                {t('settings.warnings.title')}
            </Typography>
            <ul className={styles.list}>
                {!isFileBacked && (
                    <li data-sel-role="jahia-sudo-settings-not-file-backed">{t('settings.warnings.notFileBacked')}</li>
                )}
                {warnings.map(warning => (
                    <li key={`${warning.field}-${warning.code}-${warning.message}`}>
                        {t('settings.warnings.line', {key: warningKeyLabel(t, warning.field), text: errorText(t, warning)})}
                    </li>
                ))}
            </ul>
        </section>
    );
};

WarningsPanel.propTypes = {
    warnings: PropTypes.arrayOf(PropTypes.shape({field: PropTypes.string, code: PropTypes.string,
        message: PropTypes.string})).isRequired,
    isFileBacked: PropTypes.bool.isRequired
};

export default WarningsPanel;
