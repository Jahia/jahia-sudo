import React from 'react';
import PropTypes from 'prop-types';
import {Header, LayoutContent} from '@jahia/moonstone';
import styles from './settings.module.scss';

/**
 * The frame of the page, as the React pages of the server administration of Jahia: the LayoutContent
 * of Moonstone, with the Header that holds the only heading of level 1 and the main actions. The
 * content scrolls over the whole width of the content area of the administration; the blocks of text
 * in it keep a readable length of line. The layout takes the content through its prop content, which
 * every version of Moonstone that Jahia 8.2 shares reads.
 */
const SettingsLayout = ({title, actions, isBusy, selRole, children}) => (
    <LayoutContent className={styles.page}
                   data-sel-role={selRole}
                   header={<Header title={title} mainActions={actions}/>}
                   content={(
                       <div className={styles.content} aria-busy={isBusy ? 'true' : undefined}>
                           {children}
                       </div>
                   )}/>
);

SettingsLayout.propTypes = {
    title: PropTypes.string.isRequired,
    actions: PropTypes.node,
    isBusy: PropTypes.bool,
    selRole: PropTypes.string,
    children: PropTypes.node.isRequired
};

export default SettingsLayout;
