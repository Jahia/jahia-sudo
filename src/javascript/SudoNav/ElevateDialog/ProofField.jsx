import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Input, Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../sudo.constants';
import {proofInputProps, proofTextKey} from './proof';
import styles from '../sudo.module.scss';

/**
 * The field of the proof, with its visible label, its hint and its error. The error is announced
 * when it appears, and the field refers to it. A new attempt that fails again shows the message
 * again, so that it is announced again. While the proof is checked, the field cannot change, so
 * that nothing typed then is lost when the field is emptied. The label, the field, the hint and the
 * error have the size of the body text of Moonstone, as the rest of the dialog.
 */
const ProofField = ({ids, proof, target, value, errorKey, attempt, isBusy, onChange}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const describedBy = errorKey ? `${ids.hint} ${ids.error}` : ids.hint;

    return (
        <div className={styles.field}>
            <Typography component="label" variant="body" weight="bold" htmlFor={ids.field}>
                {t(proofTextKey(proof, 'label'), {type: proof})}
            </Typography>
            <Input id={ids.field}
                   size="big"
                   data-sel-role="jahia-sudo-proof"
                   value={value}
                   aria-describedby={describedBy}
                   aria-invalid={errorKey ? 'true' : undefined}
                   aria-required="true"
                   aria-busy={isBusy ? 'true' : undefined}
                   isReadOnly={Boolean(isBusy)}
                   spellCheck={false}
                   autoCapitalize="none"
                   {...proofInputProps(proof)}
                   onChange={event => onChange(event.target.value)}/>
            <Typography component="p" variant="body" id={ids.hint}>
                {t(proofTextKey(proof, 'hint'), {target, type: proof})}
            </Typography>
            {errorKey && (
                <Typography key={attempt}
                            component="p"
                            variant="body"
                            weight="bold"
                            id={ids.error}
                            role="alert"
                            className={styles.error}
                            data-sel-role="jahia-sudo-error"
                >
                    {t(errorKey)}
                </Typography>
            )}
        </div>
    );
};

ProofField.propTypes = {
    ids: PropTypes.shape({field: PropTypes.string, hint: PropTypes.string, error: PropTypes.string}).isRequired,
    proof: PropTypes.string.isRequired,
    target: PropTypes.string.isRequired,
    value: PropTypes.string.isRequired,
    errorKey: PropTypes.string,
    attempt: PropTypes.number.isRequired,
    isBusy: PropTypes.bool,
    onChange: PropTypes.func.isRequired
};

export default ProofField;
