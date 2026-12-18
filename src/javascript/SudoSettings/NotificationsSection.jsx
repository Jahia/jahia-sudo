import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import CheckboxField from './CheckboxField';
import SettingsSection from './SettingsSection';
import styles from './settings.module.scss';

/** The mail about a change, and whether the mail service of Jahia can send it. */
const NotificationsSection = ({bind, notificationStatus}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const notify = bind('notifyOnConfigChange');
    const isReady = notificationStatus === 'READY';

    return (
        <SettingsSection id="jahia-sudo-settings-notifications" title={t('settings.notifications.title')}>
            <CheckboxField {...notify}
                           isChecked={notify.value}
                           label={t('settings.notifications.notifyOnConfigChange.label')}
                           help={t('settings.notifications.notifyOnConfigChange.help')}/>
            <Typography component="p"
                        variant="body"
                        className={isReady ? styles.text : styles.warning}
                        data-sel-role="jahia-sudo-settings-mail-status"
                        data-status={notificationStatus}
            >
                {t(`settings.notifications.status.${notificationStatus}`,
                    {defaultValue: t('settings.notifications.status.LAST_SEND_FAILED')})}
            </Typography>
        </SettingsSection>
    );
};

NotificationsSection.propTypes = {
    bind: PropTypes.func.isRequired,
    notificationStatus: PropTypes.string.isRequired
};

export default NotificationsSection;
