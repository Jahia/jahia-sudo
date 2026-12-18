import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import CheckboxField from './CheckboxField';
import RadioField from './RadioField';
import TextField from './TextField';
import SettingsSection from './SettingsSection';

/** The direct login of root, and where the address of a client is read. */
const RootLoginSection = ({bind}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const trust = bind('trustContainerAddress');
    const choices = [
        {value: 'allow', label: t('settings.rootLogin.mode.allow')},
        {value: 'deny', label: t('settings.rootLogin.mode.deny')}
    ];

    return (
        <SettingsSection id="jahia-sudo-settings-root-login" title={t('settings.rootLogin.title')}>
            <RadioField {...bind('rootLogin')}
                        legend={t('settings.rootLogin.mode.label')}
                        help={t('settings.rootLogin.mode.help')}
                        choices={choices}/>
            {['allowedIps', 'clientIpHeader', 'clientIpPosition'].map(field => (
                <TextField key={field}
                           {...bind(field)}
                           label={t(`settings.rootLogin.${field}.label`)}
                           help={t(`settings.rootLogin.${field}.help`)}/>
            ))}
            <CheckboxField {...trust}
                           isChecked={trust.value}
                           label={t('settings.rootLogin.trustContainerAddress.label')}
                           help={t('settings.rootLogin.trustContainerAddress.help')}/>
        </SettingsSection>
    );
};

RootLoginSection.propTypes = {
    bind: PropTypes.func.isRequired
};

export default RootLoginSection;
