import React from 'react';
import {createPortal} from 'react-dom';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {I18N_NAMESPACE} from '../sudo.constants';
import styles from '../sudo.module.scss';

/** The notice comes in the last minute of the elevation. */
export const ENDING_SOON_MINUTES = 1;

/**
 * Tells a screen reader, politely and once (an output element is a polite status), that the elevation is about to end and that the page
 * will reload. The region exists for the whole elevation, empty until the last minute, so that the
 * text that comes into it is announced. It lives in the body of the page, not in the list of the
 * navigation bar, and it never takes the focus.
 */
const EndingNotice = ({minutes}) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    const isEndingSoon = minutes > 0 && minutes <= ENDING_SOON_MINUTES;
    return createPortal(
        <output className={styles.visuallyHidden} data-sel-role="jahia-sudo-ending-notice">
            {isEndingSoon ? t('nav.elevated.endingSoon') : ''}
        </output>,
        document.body
    );
};

EndingNotice.propTypes = {
    minutes: PropTypes.number.isRequired
};

export default EndingNotice;
