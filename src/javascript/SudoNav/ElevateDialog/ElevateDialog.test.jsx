import React from 'react';
import {describe, it, expect, vi, beforeEach} from 'vitest';
import {render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MockedProvider} from '@apollo/client/testing';
import {GraphQLError} from 'graphql';
import ElevateDialog from './ElevateDialog';
import {ElevateMutation} from '../SudoNav.gql';
import {reloadPage} from '../sudo.page';

vi.mock('@jahia/moonstone', () => import('../../testing/moonstone.mock'));
vi.mock('../sudo.page', () => ({reloadPage: vi.fn()}));

const PROOF = 'correct horse battery staple';
const ROOT = {name: 'root', durationSeconds: 900, proofs: ['password']};
const DEPLOYER = {name: 'deployer', durationSeconds: 900, proofs: ['password', 'totp']};
const answer = (success, error = null) => ({data: {sudo: {elevate: {success, error}}}});
const sel = role => document.querySelector(`[data-sel-role="${role}"]`);

/** Renders the dialog; the mutation answers each call with the next answer, and records its variables. */
function renderDialog({targets = [ROOT], answers = [answer(true)], onClose = vi.fn()} = {}) {
    const calls = vi.fn();
    const toMock = given => {
        if (given instanceof Error) {
            return {error: given};
        }

        const {delay, ...result} = given;
        return {result, delay};
    };

    const mocks = answers.map(given => ({
        request: {query: ElevateMutation},
        variableMatcher: variables => {
            calls(variables);
            return true;
        },
        ...toMock(given)
    }));
    render(
        <MockedProvider mocks={mocks} addTypename={false}>
            <ElevateDialog isOpen targets={targets} onClose={onClose}/>
        </MockedProvider>
    );
    return {calls, onClose};
}

async function typeAndSubmit(user, value = PROOF) {
    await user.type(sel('jahia-sudo-proof'), value);
    await user.click(screen.getByRole('button', {name: 'Start the elevation'}));
}

beforeEach(() => {
    vi.mocked(reloadPage).mockClear();
});

describe('ElevateDialog - one target and one proof', () => {
    it('says what the user will act as, for how long, and that the page reloads', () => {
        renderDialog();

        const dialog = screen.getByRole('dialog', {name: 'Start an elevation'});
        expect(dialog).toHaveAccessibleDescription('You will act as root for 15 minutes.');
        expect(dialog).toHaveTextContent('When the elevation starts, the page reloads.');
        expect(dialog).toHaveAttribute('data-sel-role', 'jahia-sudo-elevate-dialog');
    });

    it('holds only the password field and the buttons', () => {
        renderDialog();

        const field = screen.getByLabelText('Your password');
        expect(field).toHaveAttribute('type', 'password');
        expect(field).toHaveAttribute('autocomplete', 'current-password');
        expect(field).toHaveAccessibleDescription('Type your own password, not the password of root.');
        expect(screen.queryByRole('combobox')).not.toBeInTheDocument();
        expect(screen.queryByRole('radio')).not.toBeInTheDocument();
    });

    it('starts with the button disabled until a proof is typed', async () => {
        const user = userEvent.setup();
        renderDialog();
        const submit = screen.getByRole('button', {name: 'Start the elevation'});
        expect(submit).toBeDisabled();

        await user.type(sel('jahia-sudo-proof'), 'x');

        expect(submit).toBeEnabled();
    });

    it('sends the proof in variables, once, then reloads the page', async () => {
        const user = userEvent.setup();
        const {calls} = renderDialog();

        await typeAndSubmit(user);

        await waitFor(() => expect(reloadPage).toHaveBeenCalledTimes(1));
        expect(calls).toHaveBeenCalledTimes(1);
        expect(calls).toHaveBeenCalledWith({value: PROOF, proof: 'password', target: 'root'});
    });

    it('submits with the Enter key', async () => {
        const user = userEvent.setup();
        const {calls} = renderDialog();

        await user.type(sel('jahia-sudo-proof'), `${PROOF}{Enter}`);

        await waitFor(() => expect(reloadPage).toHaveBeenCalledTimes(1));
        expect(calls).toHaveBeenCalledTimes(1);
    });

    it('writes the proof nowhere but in the request', async () => {
        const user = userEvent.setup();
        const setItem = vi.spyOn(Storage.prototype, 'setItem');
        renderDialog();

        await typeAndSubmit(user);

        await waitFor(() => expect(reloadPage).toHaveBeenCalled());
        expect(setItem).not.toHaveBeenCalled();
        expect(window.location.href).not.toContain(encodeURIComponent(PROOF));
        setItem.mockRestore();
    });
});

describe('ElevateDialog - a refusal', () => {
    it.each([
        ['PROOF_FAILED', 'The proof is not correct. Try again.'],
        ['THROTTLED', 'Too many attempts. Wait a few minutes, then try again.'],
        ['NOT_ALLOWED', 'No rule lets you act as this account with this proof.'],
        ['PROOF_UNAVAILABLE', 'The server cannot check this type of proof now.'],
        ['TARGET_UNAVAILABLE', 'This account does not exist or is locked.'],
        ['DISABLED', 'Elevation is switched off on this server.'],
        ['ALREADY_ROOT', 'You are already the root account.'],
        ['NOT_SESSION_AUTHENTICATED', 'Your session cannot start an elevation. Sign in again, then try again.'],
        ['CLUSTER_UNAVAILABLE', 'This server cannot reach the other servers of the cluster now, so it grants no' +
            ' elevation. Try again in a minute, or tell your administrator.'],
        ['ELEVATION_LIMIT', 'You started too many elevations in a short time. Wait a few minutes, then try again.']
    ])('%s keeps the dialog open, announces the reason and empties the field', async (code, message) => {
        const user = userEvent.setup();
        renderDialog({answers: [answer(false, code)]});

        await typeAndSubmit(user);

        const alert = await screen.findByRole('alert');
        expect(alert).toHaveTextContent(message);
        expect(alert).toHaveAttribute('data-sel-role', 'jahia-sudo-error');
        const field = screen.getByLabelText('Your password');
        expect(field).toHaveValue('');
        expect(field).toHaveAttribute('aria-invalid', 'true');
        expect(field).toHaveAccessibleDescription(expect.stringContaining(message));
        expect(field).toHaveFocus();
        expect(screen.getByRole('dialog')).toBeInTheDocument();
        expect(reloadPage).not.toHaveBeenCalled();
    });

    it('gives a generic message when the server does not answer', async () => {
        const user = userEvent.setup();
        renderDialog({answers: [new Error('Network down')]});

        await typeAndSubmit(user);

        expect(await screen.findByRole('alert')).toHaveTextContent('The server did not answer. Try again.');
        expect(screen.getByLabelText('Your password')).toHaveValue('');
    });

    it('gives a generic message for an error of the GraphQL API', async () => {
        const user = userEvent.setup();
        renderDialog({answers: [{errors: [new GraphQLError('Permission denied')]}]});

        await typeAndSubmit(user);

        expect(await screen.findByRole('alert')).toHaveTextContent('The server did not answer. Try again.');
    });

    it('lets the user try again after a refusal', async () => {
        const user = userEvent.setup();
        const {calls} = renderDialog({answers: [answer(false, 'PROOF_FAILED'), answer(true)]});

        await typeAndSubmit(user, 'wrong');
        await screen.findByRole('alert');
        await typeAndSubmit(user);

        await waitFor(() => expect(reloadPage).toHaveBeenCalledTimes(1));
        expect(calls).toHaveBeenLastCalledWith({value: PROOF, proof: 'password', target: 'root'});
    });
});

describe('ElevateDialog - one consistent Moonstone dialog', () => {
    // Each text of the dialog is a Typography of Moonstone of the variant body: the label does not
    // take the size of the page, and the room between the parts comes from the gap of the column.
    it('gives the body size to the paragraphs, the label, the field and the hint', () => {
        renderDialog();

        const dialog = screen.getByRole('dialog');
        const label = dialog.querySelector('label');
        expect(label).toHaveAttribute('data-variant', 'body');
        expect(label).toHaveAttribute('data-weight', 'bold');
        dialog.querySelectorAll('p').forEach(paragraph => expect(paragraph).toHaveAttribute('data-variant', 'body'));
        expect(screen.getByLabelText('Your password')).toHaveAttribute('data-size', 'big');
        expect(dialog.querySelector('form').className).toMatch(/stack/);
    });

    it('gives the body size to the label of the list, the legend and each choice', () => {
        renderDialog({targets: [DEPLOYER, ROOT]});

        const dialog = screen.getByRole('dialog');
        const texts = [...dialog.querySelectorAll('label, legend')];
        expect(texts.length).toBeGreaterThanOrEqual(4);
        texts.forEach(text => expect(text).toHaveAttribute('data-variant', 'body'));
        expect(screen.getByRole('combobox').className).toMatch(/select/);
    });

    it('shows an error in the body size, in bold', async () => {
        const user = userEvent.setup();
        renderDialog({answers: [answer(false, 'PROOF_FAILED')]});

        await typeAndSubmit(user);

        const error = await screen.findByRole('alert');
        expect(error).toHaveAttribute('data-variant', 'body');
        expect(error).toHaveAttribute('data-weight', 'bold');
    });
});

describe('ElevateDialog - several targets or proofs', () => {
    it('lets the user choose the target with a labelled list', async () => {
        const user = userEvent.setup();
        const {calls} = renderDialog({targets: [ROOT, DEPLOYER]});
        const select = screen.getByLabelText('Account to act as');
        expect(select).toHaveValue('root');
        expect(screen.queryByRole('radio')).not.toBeInTheDocument();

        await user.selectOptions(select, 'deployer');
        expect(screen.getByRole('group', {name: 'How you prove your identity'})).toBeInTheDocument();
        await typeAndSubmit(user);

        await waitFor(() => expect(calls).toHaveBeenCalledWith({value: PROOF, proof: 'password', target: 'deployer'}));
    });

    it('takes a one-time code in a numeric field for the totp proof', async () => {
        const user = userEvent.setup();
        const {calls} = renderDialog({targets: [DEPLOYER]});

        await user.click(screen.getByRole('radio', {name: 'A code from my authenticator app'}));
        const field = screen.getByLabelText('Code from your authenticator app');
        expect(field).toHaveAttribute('autocomplete', 'one-time-code');
        expect(field).toHaveAttribute('inputmode', 'numeric');
        await user.type(field, '123456');
        await user.click(screen.getByRole('button', {name: 'Start the elevation'}));

        await waitFor(() => expect(calls).toHaveBeenCalledWith({value: '123456', proof: 'totp', target: 'deployer'}));
    });

    it('empties the field when the user changes the type of proof', async () => {
        const user = userEvent.setup();
        renderDialog({targets: [DEPLOYER]});
        await user.type(sel('jahia-sudo-proof'), PROOF);

        await user.click(screen.getByRole('radio', {name: 'A code from my authenticator app'}));

        expect(sel('jahia-sudo-proof')).toHaveValue('');
    });
});

describe('ElevateDialog - while the proof is checked', () => {
    it('keeps the field read-only and busy, so that nothing typed then is lost', async () => {
        const user = userEvent.setup();
        renderDialog({answers: [{...answer(false, 'PROOF_FAILED'), delay: 50}]});

        await typeAndSubmit(user);

        const field = screen.getByLabelText('Your password');
        expect(field).toHaveAttribute('readonly');
        expect(field).toHaveAttribute('aria-busy', 'true');
        await screen.findByRole('alert');
        expect(field).not.toHaveAttribute('readonly');
        expect(field).not.toHaveAttribute('aria-busy');
    });

    it('sends one request for two quick submissions', async () => {
        const user = userEvent.setup();
        const {calls} = renderDialog({answers: [{...answer(false, 'PROOF_FAILED'), delay: 50}]});
        await user.type(sel('jahia-sudo-proof'), PROOF);

        await user.keyboard('{Enter}{Enter}');

        await screen.findByRole('alert');
        expect(calls).toHaveBeenCalledTimes(1);
    });
});

describe('ElevateDialog - changing the question', () => {
    it('forgets the last error when the user changes the type of proof', async () => {
        const user = userEvent.setup();
        renderDialog({targets: [DEPLOYER], answers: [answer(false, 'PROOF_FAILED')]});
        await typeAndSubmit(user);
        await screen.findByRole('alert');

        await user.click(screen.getByRole('radio', {name: 'A code from my authenticator app'}));

        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        expect(screen.getByLabelText('Code from your authenticator app')).not.toHaveAttribute('aria-invalid');
    });

    it('forgets the last error when the user changes the target', async () => {
        const user = userEvent.setup();
        renderDialog({targets: [ROOT, DEPLOYER], answers: [answer(false, 'PROOF_FAILED')]});
        await typeAndSubmit(user);
        await screen.findByRole('alert');

        await user.selectOptions(sel('jahia-sudo-target'), 'deployer');

        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });
});

describe('ElevateDialog - closing', () => {
    it('closes with Cancel and sends nothing', async () => {
        const user = userEvent.setup();
        const {calls, onClose} = renderDialog();
        await user.type(sel('jahia-sudo-proof'), PROOF);

        await user.click(screen.getByRole('button', {name: 'Cancel'}));

        expect(onClose).toHaveBeenCalledTimes(1);
        expect(calls).not.toHaveBeenCalled();
    });

    it('closes with the Escape key', async () => {
        const user = userEvent.setup();
        const {onClose} = renderDialog();
        await user.click(sel('jahia-sudo-proof'));

        await user.keyboard('{Escape}');

        expect(onClose).toHaveBeenCalledTimes(1);
    });

    it('forgets the proof when it closes', async () => {
        const user = userEvent.setup();
        const dialog = isOpen => (
            <MockedProvider mocks={[]} addTypename={false}>
                <ElevateDialog isOpen={isOpen} targets={[ROOT]} onClose={vi.fn()}/>
            </MockedProvider>
        );
        const {rerender} = render(dialog(true));
        await user.type(screen.getByLabelText('Your password'), PROOF);

        rerender(dialog(false));
        expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
        rerender(dialog(true));

        expect(screen.getByLabelText('Your password')).toHaveValue('');
    });

    it('does not close while the proof is being checked', async () => {
        const user = userEvent.setup();
        const {onClose} = renderDialog({answers: [{delay: Infinity, ...answer(true)}]});

        await typeAndSubmit(user);
        await user.keyboard('{Escape}');

        expect(onClose).not.toHaveBeenCalled();
        expect(screen.getByRole('button', {name: 'Checking…'})).toBeDisabled();
    });
});
