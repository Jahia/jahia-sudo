import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Button, Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import SudoModal from '../SudoNav/SudoModal';
import styles from './settings.module.scss';

/**
 * Asks, in plain words, to confirm a change whose consequence is hard to undo, or to leave the
 * page with changes that are not saved. The texts come from settings.dialogs.<kind>, with the
 * values that the text names. Cancel comes first in the order of the keyboard, and Escape cancels.
 */
const ConfirmDialog = ({kind, values, onConfirm, onCancel}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    if (!kind) {
        return null;
    }

    const prefix = `settings.dialogs.${kind}`;
    const footer = (
        <>
            <Button className={styles.button}
                    data-sel-role="jahia-sudo-settings-dialog-cancel"
                    variant="outlined"
                    label={t(`${prefix}.cancel`)}
                    onClick={onCancel}/>
            <Button className={styles.button}
                    data-sel-role="jahia-sudo-settings-dialog-confirm"
                    variant="default"
                    color="danger"
                    label={t(`${prefix}.confirm`)}
                    onClick={onConfirm}/>
        </>
    );

    return (
        <SudoModal selRole={`jahia-sudo-settings-dialog-${kind}`}
                   titleId="jahia-sudo-settings-dialog-title"
                   descriptionId="jahia-sudo-settings-dialog-text"
                   title={t(`${prefix}.title`)}
                   footer={footer}
                   onClose={onCancel}
        >
            <Typography component="p" id="jahia-sudo-settings-dialog-text" variant="body">
                {t(`${prefix}.text`, {...values, interpolation: {escapeValue: false}})}
            </Typography>
        </SudoModal>
    );
};

ConfirmDialog.propTypes = {
    kind: PropTypes.string,
    values: PropTypes.objectOf(PropTypes.string),
    onConfirm: PropTypes.func.isRequired,
    onCancel: PropTypes.func.isRequired
};

ConfirmDialog.defaultProps = {
    values: {}
};

export default ConfirmDialog;
