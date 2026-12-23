import React, {useId} from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Button, Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../sudo.constants';
import {DropMutation} from '../SudoNav.gql';
import {useSudoAction} from '../useSudoAction';
import SudoModal from '../SudoModal';
import styles from '../sudo.module.scss';

const readDrop = data => data && data.sudo && data.sudo.drop;

/**
 * Names the real user, the target account and the time left, and ends the elevation. The time
 * left is plain text: it is not announced as it changes.
 */
const ElevatedContent = ({realUser, targetUser, minutesLeft, onClose}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const base = useId();
    const titleId = `${base}-title`;
    const whoId = `${base}-who`;
    const {isLoading, errorKey, attempt, submit} = useSudoAction(DropMutation, readDrop);

    const footer = (
        <>
            <Button label={t('elevated.close')} data-sel-role="jahia-sudo-close" isDisabled={isLoading} onClick={onClose}/>
            <Button color="accent"
                    data-sel-role="jahia-sudo-drop"
                    label={isLoading ? t('elevated.dropping') : t('elevated.drop')}
                    isDisabled={isLoading}
                    onClick={() => submit({})}/>
        </>
    );

    return (
        <SudoModal selRole="jahia-sudo-elevated-dialog"
                   titleId={titleId}
                   descriptionId={whoId}
                   title={t('elevated.title')}
                   isBusy={isLoading}
                   footer={footer}
                   onClose={onClose}
        >
            <div className={styles.stack}>
                <Typography component="p" variant="body" id={whoId}>
                    {t('elevated.who', {realUser, target: targetUser})}
                </Typography>
                <Typography component="p" variant="body" data-sel-role="jahia-sudo-time-left">
                    {t('elevated.remaining', {count: minutesLeft})}
                </Typography>
                <Typography component="p" variant="body">{t('elevated.reload')}</Typography>
                {errorKey && (
                    <Typography key={attempt}
                                component="p"
                                variant="body"
                                weight="bold"
                                role="alert"
                                className={styles.error}
                                data-sel-role="jahia-sudo-error"
                    >
                        {t(errorKey)}
                    </Typography>
                )}
            </div>
        </SudoModal>
    );
};

ElevatedContent.propTypes = {
    realUser: PropTypes.string.isRequired,
    targetUser: PropTypes.string.isRequired,
    minutesLeft: PropTypes.number.isRequired,
    onClose: PropTypes.func.isRequired
};

const ElevatedDialog = ({isOpen, ...props}) => (isOpen ? <ElevatedContent {...props}/> : null);

ElevatedDialog.propTypes = {
    isOpen: PropTypes.bool.isRequired,
    realUser: PropTypes.string.isRequired,
    targetUser: PropTypes.string.isRequired,
    minutesLeft: PropTypes.number.isRequired,
    onClose: PropTypes.func.isRequired
};

export default ElevatedDialog;
