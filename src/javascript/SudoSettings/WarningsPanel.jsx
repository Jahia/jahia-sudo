import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import {errorText, keyLabel} from './settingsText';
import {isRuleKey} from './settingsForm';
import styles from './settings.module.scss';

/** A node of a cluster that cannot hear the other nodes grants and honours no elevation. */
const CLUSTER_WARNINGS = Object.freeze({
    UNAVAILABLE: 'settings.warnings.clusterUnavailable',
    STARTING: 'settings.warnings.clusterStarting'
});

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
 * shows, a node of a cluster that cannot hear the other nodes, and a configuration that no file holds. Each line starts with the word "Warning", so
 * that the colour is never the only sign.
 */
const WarningsPanel = ({warnings, isFileBacked, clusterState}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const clusterKey = CLUSTER_WARNINGS[clusterState];
    if (warnings.length === 0 && isFileBacked && !clusterKey) {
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
                {clusterKey && (
                    <li data-sel-role="jahia-sudo-settings-cluster-state">{t(clusterKey)}</li>
                )}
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
    isFileBacked: PropTypes.bool.isRequired,
    clusterState: PropTypes.string
};

export default WarningsPanel;
