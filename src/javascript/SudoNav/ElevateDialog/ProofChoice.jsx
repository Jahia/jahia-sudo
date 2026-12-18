import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../sudo.constants';
import {proofTextKey} from './proof';
import styles from '../sudo.module.scss';

/**
 * The choices that appear only when there is something to choose: the target account when the
 * rules give several, the type of proof when the target accepts several. Native controls, each
 * with a visible label, so that every browser and screen reader knows them. The labels and the
 * legend are Typography of Moonstone, of the size of the body text, as the rest of the dialog.
 */
const ProofChoice = ({ids, targets, target, proof, isDisabled, onTargetChange, onProofChange}) => {
    const {t} = useTranslation(I18N_NAMESPACE);

    return (
        <>
            {targets.length > 1 && (
                <div className={styles.field}>
                    <Typography component="label" variant="body" weight="bold" htmlFor={ids.target}>
                        {t('elevate.target')}
                    </Typography>
                    <select id={ids.target}
                            className={styles.select}
                            data-sel-role="jahia-sudo-target"
                            value={target.name}
                            disabled={isDisabled}
                            onChange={event => onTargetChange(event.target.value)}
                    >
                        {targets.map(option => <option key={option.name} value={option.name}>{option.name}</option>)}
                    </select>
                </div>
            )}
            {target.proofs.length > 1 && (
                <fieldset className={styles.field} disabled={isDisabled}>
                    <Typography component="legend" variant="body" weight="bold">{t('elevate.proofType')}</Typography>
                    {target.proofs.map(type => (
                        <Typography key={type} component="label" variant="body" className={styles.choice}>
                            <input type="radio"
                                   name={ids.proofType}
                                   value={type}
                                   checked={type === proof}
                                   data-sel-role={`jahia-sudo-proof-type-${type}`}
                                   onChange={() => onProofChange(type)}/>
                            {t(proofTextKey(type, 'choice'), {type})}
                        </Typography>
                    ))}
                </fieldset>
            )}
        </>
    );
};

const targetShape = PropTypes.shape({name: PropTypes.string.isRequired, proofs: PropTypes.arrayOf(PropTypes.string)});

ProofChoice.propTypes = {
    ids: PropTypes.shape({target: PropTypes.string, proofType: PropTypes.string}).isRequired,
    targets: PropTypes.arrayOf(targetShape).isRequired,
    target: targetShape.isRequired,
    proof: PropTypes.string.isRequired,
    isDisabled: PropTypes.bool,
    onTargetChange: PropTypes.func.isRequired,
    onProofChange: PropTypes.func.isRequired
};

export default ProofChoice;
