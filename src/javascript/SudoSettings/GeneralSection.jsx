import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import CheckboxField from './CheckboxField';
import TextField from './TextField';
import SettingsSection from './SettingsSection';
import {NUMBER_FIELDS} from './settingsForm';

/** Enabled, and the numbers of an elevation. */
const GeneralSection = ({bind}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const enabled = bind('enabled');

    return (
        <SettingsSection id="jahia-sudo-settings-general" title={t('settings.general.title')}>
            <CheckboxField {...enabled}
                           isChecked={enabled.value}
                           label={t('settings.general.enabled.label')}
                           help={t('settings.general.enabled.help')}/>
            {NUMBER_FIELDS.map(field => (
                <TextField key={field}
                           {...bind(field)}
                           isRequired
                           inputMode="numeric"
                           label={t(`settings.general.${field}.label`)}
                           help={t(`settings.general.${field}.help`)}/>
            ))}
        </SettingsSection>
    );
};

GeneralSection.propTypes = {
    bind: PropTypes.func.isRequired
};

export default GeneralSection;
