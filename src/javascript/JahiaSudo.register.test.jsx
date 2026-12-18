import {describe, it, expect, vi} from 'vitest';
import {registry} from '@jahia/ui-extender';
import register from './JahiaSudo.register';

vi.mock('@jahia/moonstone', () => import('./testing/moonstone.mock'));

describe('the registration of the entry', () => {
    it('adds one entry to the profile group at the bottom of the navigation bar', () => {
        register();

        const entries = registry.find({type: 'primary-nav-item', target: 'nav-root-profile'});
        expect(entries.map(entry => entry.key)).toEqual(['jahia-sudo']);
        expect(entries[0].targets).toEqual([{id: 'nav-root-profile', priority: 2}]);
        expect(typeof entries[0].render).toBe('function');
    });
});
