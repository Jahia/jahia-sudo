import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Button, Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import TextField from './TextField';
import {RULE_ATTRIBUTES} from './settingsForm';
import styles from './settings.module.scss';

/** A rule always names its target and its proofs: an empty value never means root or the password. */
const REQUIRED_ATTRIBUTES = Object.freeze(['id', 'target', 'proofs']);

/** One rule: its five fields in a fieldset, and the button that removes it. */
const RuleEditor = ({index, rule, bindRule, onRemove}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const name = rule.id.trim() || t('settings.rules.unnamed');

    return (
        <fieldset className={styles.rule} data-sel-role="jahia-sudo-settings-rule">
            <Typography component="legend" variant="subheading" weight="bold" className={styles.ruleLegend}>
                {t('settings.rules.legend', {number: index + 1, name})}
            </Typography>
            {RULE_ATTRIBUTES.map(attribute => (
                <TextField key={attribute}
                           {...bindRule(index, attribute)}
                           isRequired={REQUIRED_ATTRIBUTES.includes(attribute)}
                           label={t(`settings.rules.${attribute}.label`)}
                           help={t(`settings.rules.${attribute}.help`)}/>
            ))}
            <Button className={styles.button}
                    data-sel-role="jahia-sudo-settings-rule-remove"
                    variant="outlined"
                    label={t('settings.rules.remove', {number: index + 1, name})}
                    onClick={() => onRemove(index)}/>
        </fieldset>
    );
};

RuleEditor.propTypes = {
    index: PropTypes.number.isRequired,
    rule: PropTypes.shape({key: PropTypes.string, id: PropTypes.string}).isRequired,
    bindRule: PropTypes.func.isRequired,
    onRemove: PropTypes.func.isRequired
};

export default RuleEditor;
