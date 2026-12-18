import React from 'react';
import {describe, it, expect, vi, beforeEach} from 'vitest';
import {render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MockedProvider} from '@apollo/client/testing';
import SudoNavItem from './SudoNavItem';
import {SudoStateQuery} from '../SudoNav.gql';
import {reloadPage} from '../sudo.page';

vi.mock('@jahia/moonstone', () => import('../../testing/moonstone.mock'));
vi.mock('../sudo.page', () => ({reloadPage: vi.fn()}));

const NOT_ELEVATED = {elevated: false, realUser: 'alice', targetUser: null, remainingSeconds: 0};
const ELEVATED = {elevated: true, realUser: 'alice', targetUser: 'root', remainingSeconds: 840};
const ROOT_BY_PASSWORD = [{name: 'root', durationSeconds: 900, proofs: [{type: 'password', available: true}]}];
const state = (status, targets) => ({request: {query: SudoStateQuery}, result: {data: {sudo: {status, targets}}}});

/** The props that the navigation group of jahia-ui-root gives to each entry, through cloneElement. */
const GROUP_PROPS = {
    role: 'jahia-sudo-menu-item',
    'data-registry-key': 'primary-nav-item:jahia-sudo',
    'data-registry-target': 'nav-root-profile:2'
};

function renderItem(...mocks) {
    return render(
        <MockedProvider mocks={mocks} addTypename={false}>
            <ul><SudoNavItem {...GROUP_PROPS}/></ul>
        </MockedProvider>
    );
}

/** Lets the mocked server answer: MockedProvider answers on a later turn of the event loop. */
const settle = () => new Promise(resolve => {
    setTimeout(resolve, 20);
});

const entry = () => document.querySelector('[data-sel-role="jahia-sudo-nav-item"]');

beforeEach(() => {
    vi.mocked(reloadPage).mockClear();
});

describe('SudoNavItem - when it shows', () => {
    it('shows nothing to a user that no rule names', async () => {
        const {container} = renderItem(state(NOT_ELEVATED, []));

        await settle();
        expect(container.querySelector('ul')).toBeEmptyDOMElement();
        expect(entry()).toBeNull();
    });

    it('shows nothing when no proof of the user can be checked', async () => {
        renderItem(state(NOT_ELEVATED, [{name: 'root', durationSeconds: 900, proofs: [{type: 'totp', available: false}]}]));

        await settle();
        expect(entry()).toBeNull();
    });

    it('shows nothing when the server does not answer', async () => {
        renderItem({request: {query: SudoStateQuery}, error: new Error('Field sudo is undefined')});

        await settle();
        expect(entry()).toBeNull();
    });

    it('shows a button for a user that a rule names', async () => {
        renderItem(state(NOT_ELEVATED, ROOT_BY_PASSWORD));

        const button = await screen.findByRole('button', {name: 'Elevation: not active. Open to start an elevation.'});
        expect(button).toBe(entry());
        expect(button).toHaveAttribute('tabindex', '0');
        expect(button).toHaveAttribute('aria-haspopup', 'dialog');
        expect(button).toHaveAttribute('aria-expanded', 'false');
        expect(button).toHaveAttribute('data-sel-state', 'not-elevated');
        expect(button).toHaveAttribute('data-registry-key', 'primary-nav-item:jahia-sudo');
        expect(button).toHaveTextContent('Elevation');
        expect(button).toHaveTextContent('Not active');
        expect(screen.getByTestId('icon-lock')).toBeInTheDocument();
    });
});

describe('SudoNavItem - opening the dialog', () => {
    it.each([
        ['a click', user => user.click(entry())],
        ['the Enter key', async user => {
            entry().focus();
            await user.keyboard('{Enter}');
        }],
        ['the Space key', async user => {
            entry().focus();
            await user.keyboard(' ');
        }]
    ])('opens the dialog of the elevation with %s', async (how, act) => {
        const user = userEvent.setup();
        renderItem(state(NOT_ELEVATED, ROOT_BY_PASSWORD));
        await screen.findByRole('button', {name: /Elevation: not active/});

        await act(user);

        expect(screen.getByRole('dialog', {name: 'Start an elevation'})).toBeInTheDocument();
        expect(entry()).toHaveAttribute('aria-expanded', 'true');
    });
});

describe('SudoNavItem - during an elevation', () => {
    it('shows the target and the time left in its text, its tooltip and its name', async () => {
        renderItem(state(ELEVATED, ROOT_BY_PASSWORD));

        const button = await screen.findByRole('button', {
            name: 'Acting as root, 14 min left. Elevation active: open to end it.'
        });
        expect(button).toHaveAttribute('data-sel-state', 'elevated');
        expect(button).toHaveAttribute('title', 'Acting as root, 14 minutes left');
        expect(button).toHaveTextContent('Acting as root');
        expect(button).toHaveTextContent('14 min left');
        expect(screen.getByTestId('icon-unlock')).toBeInTheDocument();
        expect(screen.queryByTestId('icon-lock')).not.toBeInTheDocument();
    });

    it('shows even when the answer of the rules is empty', async () => {
        renderItem(state(ELEVATED, []));

        expect(await screen.findByRole('button', {name: /^Acting as root/})).toBeInTheDocument();
    });

    it('opens the dialog that ends the elevation', async () => {
        const user = userEvent.setup();
        renderItem(state(ELEVATED, ROOT_BY_PASSWORD));

        await user.click(await screen.findByRole('button', {name: /^Acting as root/}));

        expect(screen.getByRole('dialog', {name: 'Elevation active'})).toHaveTextContent('Time left: 14 minutes.');
    });

    it('reads the state again and reloads the page when the time is over', async () => {
        renderItem(
            state({...ELEVATED, remainingSeconds: 0}, ROOT_BY_PASSWORD),
            state(NOT_ELEVATED, ROOT_BY_PASSWORD)
        );

        await waitFor(() => expect(reloadPage).toHaveBeenCalledTimes(1));
    });

    it('holds the words it shows in its accessible name', async () => {
        renderItem(state(ELEVATED, ROOT_BY_PASSWORD));

        const button = await screen.findByRole('button', {name: /^Acting as root/});
        const name = button.getAttribute('aria-label');
        expect(name).toContain('Acting as root');
        expect(name).toContain('14 min left');
    });

    it('never shows 0 minutes while the time of a new elevation starts to count', async () => {
        renderItem(state(ELEVATED, ROOT_BY_PASSWORD));

        const button = await screen.findByRole('button', {name: /^Acting as root/});
        expect(button).not.toHaveTextContent('0 min left');
    });

    it('says in a polite status, in the last minute, that the page will reload', async () => {
        renderItem(state({...ELEVATED, remainingSeconds: 45}, ROOT_BY_PASSWORD));

        await screen.findByRole('button', {name: /^Acting as root, 1 min left/});
        const notice = screen.getByRole('status');
        expect(notice.tagName).toBe('OUTPUT');
        expect(notice).toHaveTextContent('Your elevation ends in less than a minute. The page will then reload');
        expect(document.body).toContainElement(notice);
        expect(notice.closest('ul')).toBeNull();
    });

    it('keeps the status empty before the last minute', async () => {
        renderItem(state(ELEVATED, ROOT_BY_PASSWORD));

        await screen.findByRole('button', {name: /^Acting as root/});
        expect(screen.getByRole('status')).toBeEmptyDOMElement();
    });
});
