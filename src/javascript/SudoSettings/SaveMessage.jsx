import React, {forwardRef} from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Button, Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import {reloadPage} from '../SudoNav/sudo.page';
import {MESSAGE} from './useSettingsForm';
import styles from './settings.module.scss';

const GOOD_NEWS = new Set([MESSAGE.SAVED, MESSAGE.UNCHANGED, MESSAGE.RELOADED]);

/**
 * The message after a save. A success is an output element, which is a polite status; a refusal is
 * an alert. Each message says in
 * words whether it is a success or a problem: the colour is never the only sign. The page moves
 * the focus to it, so that the next step is the action that it offers.
 */
const SaveMessage = forwardRef(({message, onReloadSettings}, ref) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    if (!message || message.type === MESSAGE.INVALID) {
        return null;
    }

    const isGood = GOOD_NEWS.has(message.type);
    const Frame = isGood ? 'output' : 'div';
    return (
        <Frame ref={ref}
               tabIndex={-1}
               role={isGood ? undefined : 'alert'}
               className={`${styles.message} ${isGood ? styles.success : styles.problem}`}
               data-sel-role="jahia-sudo-settings-message"
               data-type={message.type}
        >
            <Typography component="p" variant="body" weight="bold" className={styles.messageText}>
                {t(`settings.messages.${message.type}`)}
            </Typography>
            {message.type === MESSAGE.CONFLICT && (
                <Button className={styles.button}
                        data-sel-role="jahia-sudo-settings-reload"
                        variant="outlined"
                        label={t('settings.actions.reloadSettings')}
                        onClick={onReloadSettings}/>
            )}
            {message.type === MESSAGE.ACCESS_LOST && (
                <Button className={styles.button}
                        data-sel-role="jahia-sudo-settings-reload-page"
                        variant="outlined"
                        label={t('settings.actions.reloadPage')}
                        onClick={reloadPage}/>
            )}
        </Frame>
    );
});

SaveMessage.displayName = 'SaveMessage';

SaveMessage.propTypes = {
    message: PropTypes.shape({type: PropTypes.string}),
    onReloadSettings: PropTypes.func.isRequired
};

export default SaveMessage;
