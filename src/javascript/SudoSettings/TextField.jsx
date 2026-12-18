import React from 'react';
import PropTypes from 'prop-types';
import {Input, Typography} from '@jahia/moonstone';
import FieldErrors from './FieldErrors';
import styles from './settings.module.scss';

/**
 * A field of text with its visible label, its help and its errors. The help states what the
 * module accepts; the field refers to the help and to the errors. The label and the help have the
 * size of the body text of Moonstone; the field is of the big size of Moonstone, with the same text.
 */
const TextField = ({id, label, help, value, errors, isRequired, inputMode, onChange}) => {
    const hasErrors = Boolean(errors && errors.length > 0);
    const describedBy = hasErrors ? `${id}-help ${id}-error` : `${id}-help`;

    return (
        <div className={styles.field}>
            <Typography component="label" variant="body" weight="bold" htmlFor={id}>{label}</Typography>
            <Input id={id}
                   size="big"
                   data-sel-role={id}
                   value={value}
                   inputMode={inputMode}
                   aria-describedby={describedBy}
                   aria-invalid={hasErrors ? 'true' : undefined}
                   aria-required={isRequired ? 'true' : undefined}
                   spellCheck={false}
                   autoCapitalize="none"
                   autoComplete="off"
                   onChange={event => onChange(event.target.value)}/>
            <Typography component="p" variant="body" id={`${id}-help`}>{help}</Typography>
            <FieldErrors id={`${id}-error`} errors={errors}/>
        </div>
    );
};

TextField.propTypes = {
    id: PropTypes.string.isRequired,
    label: PropTypes.string.isRequired,
    help: PropTypes.string.isRequired,
    value: PropTypes.string.isRequired,
    errors: PropTypes.array,
    isRequired: PropTypes.bool,
    inputMode: PropTypes.string,
    onChange: PropTypes.func.isRequired
};

export default TextField;
