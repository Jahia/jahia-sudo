import React from 'react';
import PropTypes from 'prop-types';
import {Typography} from '@jahia/moonstone';
import styles from './settings.module.scss';

/** A section of the page, named by its heading of level 2. */
const SettingsSection = ({id, title, children}) => (
    <section aria-labelledby={`${id}-title`} className={styles.section} data-sel-role={id}>
        <Typography component="h2" id={`${id}-title`} className={styles.sectionTitle}>{title}</Typography>
        {children}
    </section>
);

SettingsSection.propTypes = {
    id: PropTypes.string.isRequired,
    title: PropTypes.string.isRequired,
    children: PropTypes.node
};

export default SettingsSection;
