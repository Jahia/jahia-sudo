import React from 'react';
import PropTypes from 'prop-types';
import {Typography} from '@jahia/moonstone';
import FieldErrors from './FieldErrors';
import styles from './settings.module.scss';

/** A native check box with its label, its help and its errors; the label is part of the target. */
const CheckboxField = ({id, label, help, isChecked, errors, onChange}) => {
    const hasErrors = Boolean(errors && errors.length > 0);
    const describedBy = hasErrors ? `${id}-help ${id}-error` : `${id}-help`;

    return (
        <div className={styles.field}>
            <Typography component="label" variant="body" weight="bold" htmlFor={id} className={styles.choice}>
                <input id={id}
                       type="checkbox"
                       data-sel-role={id}
                       className={styles.checkbox}
                       checked={isChecked}
                       aria-describedby={describedBy}
                       aria-invalid={hasErrors ? 'true' : undefined}
                       onChange={event => onChange(event.target.checked)}/>
                <span>{label}</span>
            </Typography>
            <Typography component="p" variant="body" id={`${id}-help`}>{help}</Typography>
            <FieldErrors id={`${id}-error`} errors={errors}/>
        </div>
    );
};

CheckboxField.propTypes = {
    id: PropTypes.string.isRequired,
    label: PropTypes.string.isRequired,
    help: PropTypes.string.isRequired,
    isChecked: PropTypes.bool.isRequired,
    errors: PropTypes.array,
    onChange: PropTypes.func.isRequired
};

export default CheckboxField;
