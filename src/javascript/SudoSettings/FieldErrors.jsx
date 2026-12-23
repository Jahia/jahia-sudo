import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../SudoNav/sudo.constants';
import {errorText} from './settingsText';
import styles from './settings.module.scss';

/**
 * The errors of a field, under it. The field refers to them through aria-describedby; the summary
 * at the top of the page announces them, so they are not announced a second time here.
 */
const FieldErrors = ({id, errors}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    if (!errors || errors.length === 0) {
        return null;
    }

    return (
        <div id={id} className={styles.error} data-sel-role="jahia-sudo-settings-field-error">
            {errors.map(error => (
                <Typography key={error.code} component="p" variant="body" weight="bold" className={styles.errorLine}>
                    {errorText(t, error)}
                </Typography>
            ))}
        </div>
    );
};

FieldErrors.propTypes = {
    id: PropTypes.string.isRequired,
    errors: PropTypes.arrayOf(PropTypes.shape({code: PropTypes.string, message: PropTypes.string}))
};

export default FieldErrors;
