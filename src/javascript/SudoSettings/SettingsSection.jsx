import React from 'react';
import PropTypes from 'prop-types';
import {Paper, Typography} from '@jahia/moonstone';
import styles from './settings.module.scss';

/** A section of the page: a panel of Moonstone, named by its heading of level 2. */
const SettingsSection = ({id, title, children}) => (
    <Paper aria-labelledby={`${id}-title`} className={styles.panel} data-sel-role={id}>
        <Typography component="h2" variant="heading" weight="bold" id={`${id}-title`}>{title}</Typography>
        {children}
    </Paper>
);

SettingsSection.propTypes = {
    id: PropTypes.string.isRequired,
    title: PropTypes.string.isRequired,
    children: PropTypes.node
};

export default SettingsSection;
