import React from 'react';
import {describe, it, expect, vi, afterEach, onTestFinished} from 'vitest';
import {render, screen} from '@testing-library/react';
import SafeSudoNavItem from './SafeSudoNavItem';

vi.mock('./SudoNavItem', () => ({
    default: ({failure}) => {
        if (failure) {
            throw new Error(failure);
        }

        return <li data-sel-role="jahia-sudo-nav-item">entry</li>;
    }
}));

afterEach(() => {
    vi.restoreAllMocks();
});

describe('SafeSudoNavItem', () => {
    it('gives the props of the navigation group to the entry', () => {
        render(<ul><SafeSudoNavItem/></ul>);

        expect(screen.getByText('entry')).toBeInTheDocument();
    });

    it('shows nothing, and keeps the rest of the page, when the entry fails', () => {
        // React reports the error it caught on the console and to the window of the test; keep
        // the output clean.
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        const silence = event => event.preventDefault();
        window.addEventListener('error', silence);
        onTestFinished(() => window.removeEventListener('error', silence));

        render(
            <ul>
                <li>profile</li>
                <SafeSudoNavItem failure="broken"/>
            </ul>
        );

        expect(screen.getByText('profile')).toBeInTheDocument();
        expect(document.querySelector('[data-sel-role="jahia-sudo-nav-item"]')).toBeNull();
    });
});
