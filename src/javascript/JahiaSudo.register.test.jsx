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

    it('adds the page of the settings to the server administration, for the holders of its permission', () => {
        register();

        const routes = registry.find({type: 'adminRoute', target: 'administration-server'});
        const route = routes.find(entry => entry.key === 'jahia-sudo-settings');
        expect(route.targets).toEqual([{id: 'administration-server', priority: 25}]);
        expect(route.requiredPermission).toBe('adminSudo');
        expect(route.label).toBe('jahia-sudo:settings.menuLabel');
        expect(route.isSelectable).toBe(true);
        expect(typeof route.render).toBe('function');
    });
});
