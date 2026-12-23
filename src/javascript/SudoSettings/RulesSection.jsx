import React, {useEffect, useRef, useState} from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Button, Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import RuleEditor from './RuleEditor';
import SettingsSection from './SettingsSection';
import styles from './settings.module.scss';

const ADD_BUTTON_ID = 'jahia-sudo-settings-rule-add';

/**
 * The rules, in a list. A new rule takes the focus on its identifier. When a rule is removed, the
 * focus goes to the rule that takes its place, or to the button that adds a rule, and a polite
 * message says which rule was removed.
 */
const RulesSection = ({rules, bindRule, onAdd, onRemove}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const [announcement, setAnnouncement] = useState('');
    const focusNext = useRef(null);

    useEffect(() => {
        if (focusNext.current) {
            const element = document.getElementById(focusNext.current);
            focusNext.current = null;
            if (element) {
                element.focus();
            }
        }
    }, [rules]);

    const add = () => {
        const key = onAdd();
        focusNext.current = `jahia-sudo-settings-${key}-id`;
        setAnnouncement(t('settings.rules.added'));
    };

    const remove = index => {
        const name = rules[index].id.trim() || t('settings.rules.unnamed');
        const next = rules[index + 1] || rules[index - 1];
        focusNext.current = next ? `jahia-sudo-settings-${next.key}-id` : ADD_BUTTON_ID;
        onRemove(index);
        setAnnouncement(t('settings.rules.removed', {number: index + 1, name}));
    };

    return (
        <SettingsSection id="jahia-sudo-settings-rules" title={t('settings.rules.title')}>
            <Typography component="p" variant="body" className={styles.text}>{t('settings.rules.intro')}</Typography>
            {rules.length === 0 ? (
                <Typography component="p" variant="body" className={styles.warning} data-sel-role="jahia-sudo-settings-no-rule">
                    {t('settings.rules.none')}
                </Typography>
            ) : (
                <ol className={styles.ruleList}>
                    {rules.map((rule, index) => (
                        <li key={rule.key}>
                            <RuleEditor index={index} rule={rule} bindRule={bindRule} onRemove={remove}/>
                        </li>
                    ))}
                </ol>
            )}
            <Button id={ADD_BUTTON_ID}
                    className={styles.button}
                    data-sel-role={ADD_BUTTON_ID}
                    variant="outlined"
                    label={t('settings.rules.add')}
                    onClick={add}/>
            <output className={styles.visuallyHidden}>{announcement}</output>
        </SettingsSection>
    );
};

RulesSection.propTypes = {
    rules: PropTypes.arrayOf(PropTypes.shape({key: PropTypes.string, id: PropTypes.string})).isRequired,
    bindRule: PropTypes.func.isRequired,
    onAdd: PropTypes.func.isRequired,
    onRemove: PropTypes.func.isRequired
};

export default RulesSection;
