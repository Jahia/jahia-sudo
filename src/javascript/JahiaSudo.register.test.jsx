import {beforeEach, describe, it, expect, vi} from 'vitest';
import {registry} from '@jahia/ui-extender';
import register from './JahiaSudo.register';

vi.mock('@jahia/moonstone', () => import('./testing/moonstone.mock'));

describe('the registration of the entry', () => {
    beforeEach(() => registry.clear());

    it('adds one entry to the profile group at the bottom of the navigation bar', () => {
        register();

        const entries = registry.find({type: 'primary-nav-item', target: 'nav-root-profile'});
        expect(entries.map(entry => entry.key)).toEqual(['jahia-sudo']);
        expect(entries[0].targets).toEqual([{id: 'nav-root-profile', priority: 2}]);
        expect(typeof entries[0].render).toBe('function');
    });

    it('adds the page of the settings to the group Users and Roles, after the entries of Jahia', () => {
        register();

        const routes = registry.find({type: 'adminRoute', target: 'administration-server-usersAndRoles'});
        const route = routes.find(entry => entry.key === 'jahia-sudo-settings');
        // One entry only: the page is not at the top level of the server administration any more.
        expect(registry.find({type: 'adminRoute'}).map(entry => entry.key)).toEqual(['jahia-sudo-settings']);
        expect(registry.find({type: 'adminRoute', target: 'administration-server'})).toEqual([]);
        // The last entry of Jahia in the group, the properties of root, has the priority 70.
        expect(route.targets).toEqual([{id: 'administration-server-usersAndRoles', priority: 80}]);
        expect(route.requiredPermission).toBe('adminSudo');
        expect(route.label).toBe('jahia-sudo:settings.menuLabel');
        expect(route.isSelectable).toBe(true);
        expect(typeof route.render).toBe('function');
    });
});
