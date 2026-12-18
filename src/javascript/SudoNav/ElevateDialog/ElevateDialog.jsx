import React, {useId, useState} from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Button, Typography} from '@jahia/moonstone';
import {I18N_NAMESPACE, MILLIS_PER_SECOND} from '../sudo.constants';
import {ElevateMutation} from '../SudoNav.gql';
import {minutesLeft} from '../sudo.time';
import {OUTCOME, useSudoAction} from '../useSudoAction';
import SudoModal from '../SudoModal';
import ProofChoice from './ProofChoice';
import ProofField from './ProofField';
import styles from '../sudo.module.scss';

const readElevation = data => data && data.sudo && data.sudo.elevate;

const useDialogIds = () => {
    const base = useId();
    return {
        title: `${base}-title`,
        intro: `${base}-intro`,
        target: `${base}-target`,
        proofType: `${base}-proof-type`,
        field: `${base}-proof`,
        hint: `${base}-hint`,
        error: `${base}-error`
    };
};

/**
 * The content of the dialog. It exists only while the dialog is open: the proof lives in its
 * state, so it is gone when the dialog closes. It is emptied when the call returns.
 */
const ElevateForm = ({targets, onClose}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const ids = useDialogIds();
    const [targetName, setTargetName] = useState(targets[0].name);
    const [chosenProof, setChosenProof] = useState(targets[0].proofs[0]);
    const [value, setValue] = useState('');
    const {isLoading, errorKey, attempt, submit, reset} = useSudoAction(ElevateMutation, readElevation);
    const target = targets.find(candidate => candidate.name === targetName) || targets[0];
    const proof = target.proofs.includes(chosenProof) ? chosenProof : target.proofs[0];
    const canSubmit = value !== '' && !isLoading;

    const changeTarget = name => {
        const next = targets.find(candidate => candidate.name === name) || targets[0];
        setTargetName(next.name);
        setChosenProof(next.proofs[0]);
        setValue('');
        reset();
    };

    const changeProof = type => {
        setChosenProof(type);
        setValue('');
        reset();
    };

    const start = async event => {
        if (event) {
            event.preventDefault();
        }

        if (!canSubmit) {
            return;
        }

        const outcome = await submit({value, proof, target: target.name});
        if (outcome === OUTCOME.BUSY) {
            return;
        }

        setValue('');
        if (outcome === OUTCOME.FAILED) {
            const field = document.getElementById(ids.field);
            if (field) {
                field.focus();
            }
        }
    };

    const footer = (
        <>
            <Button label={t('cancel')} data-sel-role="jahia-sudo-cancel" isDisabled={isLoading} onClick={onClose}/>
            <Button color="accent"
                    data-sel-role="jahia-sudo-elevate-submit"
                    label={isLoading ? t('elevate.submitting') : t('elevate.submit')}
                    isDisabled={!canSubmit}
                    onClick={start}/>
        </>
    );

    return (
        <SudoModal selRole="jahia-sudo-elevate-dialog"
                   titleId={ids.title}
                   descriptionId={ids.intro}
                   title={t('elevate.title')}
                   isBusy={isLoading}
                   footer={footer}
                   onClose={onClose}
        >
            <form noValidate onSubmit={start}>
                <Typography component="p" id={ids.intro} className={styles.paragraph}>
                    {t('elevate.intro', {
                        target: target.name,
                        count: minutesLeft(target.durationSeconds * MILLIS_PER_SECOND)
                    })}
                </Typography>
                <Typography component="p" className={styles.paragraph}>{t('elevate.reload')}</Typography>
                <ProofChoice ids={ids}
                             targets={targets}
                             target={target}
                             proof={proof}
                             isDisabled={isLoading}
                             onTargetChange={changeTarget}
                             onProofChange={changeProof}/>
                <ProofField ids={ids}
                            proof={proof}
                            target={target.name}
                            value={value}
                            errorKey={errorKey}
                            attempt={attempt}
                            isBusy={isLoading}
                            onChange={setValue}/>
            </form>
        </SudoModal>
    );
};

const targetsShape = PropTypes.arrayOf(PropTypes.shape({
    name: PropTypes.string.isRequired,
    durationSeconds: PropTypes.number.isRequired,
    proofs: PropTypes.arrayOf(PropTypes.string).isRequired
}));

ElevateForm.propTypes = {
    targets: targetsShape.isRequired,
    onClose: PropTypes.func.isRequired
};

/**
 * Asks for the proof and starts an elevation. On success the page reloads; on a refusal the
 * dialog stays open and says why.
 */
const ElevateDialog = ({isOpen, targets, onClose}) => (
    isOpen && targets.length > 0 ? <ElevateForm targets={targets} onClose={onClose}/> : null
);

ElevateDialog.propTypes = {
    isOpen: PropTypes.bool.isRequired,
    targets: targetsShape.isRequired,
    onClose: PropTypes.func.isRequired
};

export default ElevateDialog;
