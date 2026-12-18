import React from 'react';
import PropTypes from 'prop-types';
import {Typography} from '@jahia/moonstone';
import FieldErrors from './FieldErrors';
import styles from './settings.module.scss';

/**
 * A group of native radio buttons in a fieldset. The id of the group is the id of its first
 * choice, so that focus can go to the group when it has an error.
 */
const RadioField = ({id, legend, help, value, choices, errors, onChange}) => {
    const hasErrors = Boolean(errors && errors.length > 0);
    const describedBy = hasErrors ? `${id}-help ${id}-error` : `${id}-help`;

    return (
        <fieldset className={styles.field} aria-describedby={describedBy}>
            <legend className={styles.label}>{legend}</legend>
            {choices.map((choice, index) => {
                const choiceId = index === 0 ? id : `${id}-${choice.value}`;
                return (
                    <label key={choice.value} htmlFor={choiceId} className={styles.choice}>
                        <input id={choiceId}
                               type="radio"
                               name={id}
                               data-sel-role={`${id}-${choice.value}`}
                               className={styles.checkbox}
                               value={choice.value}
                               checked={value === choice.value}
                               aria-invalid={hasErrors ? 'true' : undefined}
                               onChange={() => onChange(choice.value)}/>
                        <span>{choice.label}</span>
                    </label>
                );
            })}
            <Typography component="p" id={`${id}-help`} className={styles.help}>{help}</Typography>
            <FieldErrors id={`${id}-error`} errors={errors}/>
        </fieldset>
    );
};

RadioField.propTypes = {
    id: PropTypes.string.isRequired,
    legend: PropTypes.string.isRequired,
    help: PropTypes.string.isRequired,
    value: PropTypes.string.isRequired,
    choices: PropTypes.arrayOf(PropTypes.shape({value: PropTypes.string, label: PropTypes.string})).isRequired,
    errors: PropTypes.array,
    onChange: PropTypes.func.isRequired
};

export default RadioField;
