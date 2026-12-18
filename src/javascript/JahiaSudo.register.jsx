import React from 'react';
import {registry} from '@jahia/ui-extender';
import {Lock} from '@jahia/moonstone';
import SafeSudoNavItem from './SudoNav/SudoNavItem/SafeSudoNavItem';
import SettingsPage from './SudoSettings/SettingsPage';

/**
 * The bottom part of the navigation bar of jahia-ui-root has three groups: documentation
 * ('nav-root-documentation'), profile ('nav-root-profile') and administration ('nav-root-admin').
 * The entry goes into the profile group, after the profile entry ('nav-root-profile:1'): it is
 * about who the signed-in user acts as.
 */
export const NAV_TARGET = 'nav-root-profile:2';
export const NAV_KEY = 'jahia-sudo';

/**
 * The page of the settings, at the top level of the server administration, after "Users and
 * roles" ('administration-server:20'). The server administration shows it only to a user who
 * holds administrationAccess and the permission of the module on the root node; the server
 * checks the permission again on each read and each save.
 */
export const SETTINGS_TARGET = 'administration-server:25';
export const SETTINGS_KEY = 'jahia-sudo-settings';
export const SETTINGS_PERMISSION = 'adminSudo';

export default function () {
    registry.add('primary-nav-item', NAV_KEY, {
        targets: [NAV_TARGET],
        render: () => <SafeSudoNavItem/>
    });

    registry.add('adminRoute', SETTINGS_KEY, {
        targets: [SETTINGS_TARGET],
        icon: <Lock/>,
        label: 'jahia-sudo:settings.menuLabel',
        isSelectable: true,
        requiredPermission: SETTINGS_PERMISSION,
        render: () => <SettingsPage/>
    });
}
