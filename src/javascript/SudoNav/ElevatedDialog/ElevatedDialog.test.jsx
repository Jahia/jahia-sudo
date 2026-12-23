import React from 'react';
import {describe, it, expect, vi, beforeEach} from 'vitest';
import {render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MockedProvider} from '@apollo/client/testing';
import ElevatedDialog from './ElevatedDialog';
import {DropMutation} from '../SudoNav.gql';
import {reloadPage} from '../sudo.page';

vi.mock('@jahia/moonstone', () => import('../../testing/moonstone.mock'));
vi.mock('../sudo.page', () => ({reloadPage: vi.fn()}));

const DROPPED = {data: {sudo: {drop: {success: true, error: null}}}};

function renderDialog({mocks = [{request: {query: DropMutation}, result: DROPPED}], onClose = vi.fn()} = {}) {
    render(
        <MockedProvider mocks={mocks} addTypename={false}>
            <ElevatedDialog isOpen realUser="alice" targetUser="root" minutesLeft={12} onClose={onClose}/>
        </MockedProvider>
    );
    return {onClose};
}

beforeEach(() => {
    vi.mocked(reloadPage).mockClear();
});

describe('ElevatedDialog', () => {
    it('names the real user, the target and the time left, and says that the page reloads', () => {
        renderDialog();

        const dialog = screen.getByRole('dialog', {name: 'Elevation active'});
        expect(dialog).toHaveAttribute('data-sel-role', 'jahia-sudo-elevated-dialog');
        expect(dialog).toHaveAccessibleDescription('You signed in as alice. You act as root.');
        expect(dialog).toHaveTextContent('Time left: 12 minutes.');
        expect(dialog).toHaveTextContent('When you end the elevation, or when the time is over, the page reloads.');
    });

    it('puts its paragraphs in one column, in the body size of Moonstone', () => {
        renderDialog();

        const paragraphs = [...screen.getByRole('dialog').querySelectorAll('p')];
        expect(paragraphs).toHaveLength(3);
        paragraphs.forEach(paragraph => expect(paragraph).toHaveAttribute('data-variant', 'body'));
        expect(paragraphs[0].parentElement.className).toMatch(/stack/);
    });

    it('does not put the time left in a live region', () => {
        renderDialog();

        expect(screen.getByText('Time left: 12 minutes.').closest('[aria-live]')).toBeNull();
    });

    it('ends the elevation, then reloads the page', async () => {
        const user = userEvent.setup();
        renderDialog();

        await user.click(screen.getByRole('button', {name: 'End the elevation'}));

        await waitFor(() => expect(reloadPage).toHaveBeenCalledTimes(1));
    });

    it('stays open and says so when the server does not answer', async () => {
        const user = userEvent.setup();
        renderDialog({mocks: [{request: {query: DropMutation}, error: new Error('Network down')}]});

        await user.click(screen.getByRole('button', {name: 'End the elevation'}));

        expect(await screen.findByRole('alert')).toHaveTextContent('The server did not answer. Try again.');
        expect(reloadPage).not.toHaveBeenCalled();
    });

    it('closes without ending the elevation', async () => {
        const user = userEvent.setup();
        const {onClose} = renderDialog();

        await user.click(screen.getByRole('button', {name: 'Close'}));
        expect(onClose).toHaveBeenCalledTimes(1);
        await user.keyboard('{Escape}');

        expect(onClose).toHaveBeenCalledTimes(2);
        expect(reloadPage).not.toHaveBeenCalled();
    });

    it('renders nothing when it is closed', () => {
        render(
            <MockedProvider mocks={[]} addTypename={false}>
                <ElevatedDialog isOpen={false} realUser="alice" targetUser="root" minutesLeft={12} onClose={vi.fn()}/>
            </MockedProvider>
        );

        expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });
});
