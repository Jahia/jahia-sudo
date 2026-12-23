import React from 'react';
import PropTypes from 'prop-types';
import {Typography} from '@jahia/moonstone';
import FieldErrors from './FieldErrors';
import styles from './settings.module.scss';

/**
 * A group of native radio buttons with the role radiogroup, named by its visible title: the group
 * carries the invalid state, and refers to its help and to its errors. It is a div, not a fieldset:
 * a fieldset already has the role group, which has no invalid state, and a radiogroup is
 * interactive, which a fieldset is not. The id of the group is the id of its first choice, so that
 * focus can go to the group when it has an error.
 */
const RadioField = ({id, legend, help, value, choices, errors, onChange}) => {
    const hasErrors = Boolean(errors && errors.length > 0);
    const describedBy = hasErrors ? `${id}-help ${id}-error` : `${id}-help`;

    return (
        <div role="radiogroup"
             className={styles.field}
             aria-labelledby={`${id}-legend`}
             aria-describedby={describedBy}
             aria-invalid={hasErrors ? 'true' : undefined}
        >
            <Typography component="span" variant="body" weight="bold" id={`${id}-legend`}>{legend}</Typography>
            {choices.map((choice, index) => {
                const choiceId = index === 0 ? id : `${id}-${choice.value}`;
                return (
                    <Typography key={choice.value} component="label" variant="body" htmlFor={choiceId} className={styles.choice}>
                        <input id={choiceId}
                               type="radio"
                               name={id}
                               data-sel-role={`${id}-${choice.value}`}
                               className={styles.checkbox}
                               value={choice.value}
                               checked={value === choice.value}
                               onChange={() => onChange(choice.value)}/>
                        <span>{choice.label}</span>
                    </Typography>
                );
            })}
            <Typography component="p" variant="body" id={`${id}-help`}>{help}</Typography>
            <FieldErrors id={`${id}-error`} errors={errors}/>
        </div>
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
