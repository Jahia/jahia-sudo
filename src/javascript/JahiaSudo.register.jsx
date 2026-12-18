import React from 'react';
import {registry} from '@jahia/ui-extender';
import SafeSudoNavItem from './SudoNav/SudoNavItem/SafeSudoNavItem';

/**
 * The bottom part of the navigation bar of jahia-ui-root has three groups: documentation
 * ('nav-root-documentation'), profile ('nav-root-profile') and administration ('nav-root-admin').
 * The entry goes into the profile group, after the profile entry ('nav-root-profile:1'): it is
 * about who the signed-in user acts as.
 */
export const NAV_TARGET = 'nav-root-profile:2';
export const NAV_KEY = 'jahia-sudo';

export default function () {
    registry.add('primary-nav-item', NAV_KEY, {
        targets: [NAV_TARGET],
        render: () => <SafeSudoNavItem/>
    });
}
