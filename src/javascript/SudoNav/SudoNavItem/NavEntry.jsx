import React from 'react';
import PropTypes from 'prop-types';
import {useTranslation} from 'react-i18next';
import {Lock, PrimaryNavItem, Unlock} from '@jahia/moonstone';
import {I18N_NAMESPACE} from '../sudo.constants';
import styles from '../sudo.module.scss';

const KEY_ENTER = 'Enter';
const KEY_SPACE = ' ';

/** The texts of the entry: the state is in the words, not only in a colour or an icon. */
const useEntryTexts = (isElevated, targetUser, minutes) => {
    const {t} = useTranslation(I18N_NAMESPACE);
    if (!isElevated) {
        return {label: t('nav.label'), subtitle: t('nav.subtitle'), title: t('nav.label'), name: t('nav.name')};
    }

    const values = {target: targetUser, count: minutes};
    return {
        label: t('nav.elevated.label', values),
        subtitle: t('nav.elevated.remaining', values),
        title: t('nav.elevated.title', values),
        name: t('nav.elevated.name', values)
    };
};

/**
 * The entry of the navigation bar, a button that opens a dialog. The item of Moonstone is a list
 * item; it gets the role, the focus and the keys of a button. Enter acts on key down and Space on
 * key up, as a native button does.
 */
const NavEntry = ({isElevated, targetUser, minutes, isExpanded, onOpen, ...groupProps}) => {
    const texts = useEntryTexts(isElevated, targetUser, minutes);
    const onKeyDown = event => {
        if (event.key === KEY_ENTER) {
            event.preventDefault();
            onOpen();
        } else if (event.key === KEY_SPACE) {
            event.preventDefault();
        }
    };

    const onKeyUp = event => {
        if (event.key === KEY_SPACE) {
            event.preventDefault();
            onOpen();
        }
    };

    return (
        <PrimaryNavItem {...groupProps}
                        role="button"
                        tabIndex={0}
                        aria-label={texts.name}
                        aria-haspopup="dialog"
                        aria-expanded={isExpanded}
                        title={texts.title}
                        data-sel-role="jahia-sudo-nav-item"
                        data-sel-state={isElevated ? 'elevated' : 'not-elevated'}
                        className={isElevated ? `${styles.navItem} ${styles.elevated}` : styles.navItem}
                        icon={isElevated ? <Unlock/> : <Lock/>}
                        label={texts.label}
                        subtitle={texts.subtitle}
                        onClick={onOpen}
                        onKeyDown={onKeyDown}
                        onKeyUp={onKeyUp}/>
    );
};

NavEntry.propTypes = {
    isElevated: PropTypes.bool.isRequired,
    targetUser: PropTypes.string,
    minutes: PropTypes.number.isRequired,
    isExpanded: PropTypes.bool.isRequired,
    onOpen: PropTypes.func.isRequired
};

export default NavEntry;
