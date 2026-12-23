import React from 'react';
import PropTypes from 'prop-types';
import {Modal, ModalBody, ModalFooter, ModalHeader} from '@jahia/moonstone';
import styles from './sudo.module.scss';

/**
 * The frame of both dialogs. The Modal of Moonstone traps the focus, gives it back to the entry
 * when it closes, and closes on Escape. This frame names the dialog by its title, describes it by
 * its first paragraph, and keeps it open while a request runs: the page reloads at its end.
 */
const SudoModal = ({selRole, titleId, descriptionId, title, isBusy, onClose, footer, children}) => (
    <Modal isOpen
           size="small"
           data-sel-role={selRole}
           aria-labelledby={titleId}
           aria-describedby={descriptionId}
           onOpenChange={open => {
               if (!open && !isBusy) {
                   onClose();
               }
           }}
    >
        <>
            <ModalHeader title={<span id={titleId}>{title}</span>}/>
            <ModalBody>{children}</ModalBody>
            <ModalFooter className={styles.footer}>{footer}</ModalFooter>
        </>
    </Modal>
);

SudoModal.propTypes = {
    selRole: PropTypes.string.isRequired,
    titleId: PropTypes.string.isRequired,
    descriptionId: PropTypes.string.isRequired,
    title: PropTypes.string.isRequired,
    isBusy: PropTypes.bool,
    onClose: PropTypes.func.isRequired,
    footer: PropTypes.node.isRequired,
    children: PropTypes.node.isRequired
};

export default SudoModal;
