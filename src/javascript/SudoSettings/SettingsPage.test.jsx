import React from 'react';
import {describe, it, expect, vi, beforeEach} from 'vitest';
import {fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MockedProvider} from '@apollo/client/testing';
import {GraphQLError} from 'graphql';
import SettingsPage from './SettingsPage';
import {SaveSettingsMutation, SettingsQuery} from './settings.gql';
import {reloadPage} from '../SudoNav/sudo.page';
import {settingsAnswer} from '../testing/settings.fixture';

vi.mock('@jahia/moonstone', () => import('../testing/moonstone.mock'));
vi.mock('../SudoNav/sudo.page', () => ({reloadPage: vi.fn()}));

const sel = role => document.querySelector(`[data-sel-role="${role}"]`);
const saveAnswer = (status, extra = {}) => ({data: {sudo: {saveSettings: {success: status === 'SAVED' ||
    status === 'UNCHANGED', status, revision: 'rev-2', fieldErrors: [], confirmations: [], warnings: [], ...extra}}}});
const denied = () => ({errors: [new GraphQLError('Access denied')]});

/**
 * Renders the page. The query answers each read with the next of reads; the mutation answers each
 * save with the next of saves, and records its variables.
 */
function renderPage({reads = [settingsAnswer()], saves = []} = {}) {
    const calls = vi.fn();
    const mocks = [
        ...reads.map(result => ({request: {query: SettingsQuery}, result})),
        ...saves.map(({delay, ...result}) => ({
            request: {query: SaveSettingsMutation},
            variableMatcher: variables => {
                calls(variables);
                return true;
            },
            result,
            delay
        }))
    ];
    render(
        <MockedProvider mocks={mocks} addTypename={false}>
            <SettingsPage/>
        </MockedProvider>
    );
    return {calls, user: userEvent.setup()};
}

const field = label => screen.getByLabelText(label);
const saveButton = () => screen.getByRole('button', {name: 'Save the settings'});
const loaded = () => screen.findByRole('heading', {level: 2, name: 'General'});

beforeEach(() => {
    vi.mocked(reloadPage).mockClear();
});

describe('SettingsPage - reading', () => {
    it('shows each setting in a field bound to its label and its help, with headings in order', async () => {
        renderPage();
        await loaded();

        expect(screen.getByRole('heading', {level: 1, name: 'Sudo settings'})).toBeInTheDocument();
        expect(screen.getAllByRole('heading', {level: 2}).map(heading => heading.textContent))
            .toEqual(['General', 'Rules', 'Direct login of root', 'Notifications']);
        expect(field('Duration of an elevation (seconds)')).toHaveValue('900');
        expect(field('Duration of an elevation (seconds)')).toHaveAccessibleDescription(/From 30 to 3600 seconds/);
        expect(field('Elevation is switched on')).toBeChecked();
        expect(field('Users')).toHaveValue('alice, bob');
        expect(field('Addresses still allowed under deny')).toHaveValue('127.0.0.1, ::1');
        expect(screen.getByRole('radio', {name: 'Allow'})).toBeChecked();
        expect(sel('jahia-sudo-settings-mail-status')).toHaveTextContent('Mail can be sent');
    });

    it('shows the warnings of the module and a configuration that no file holds at the top', async () => {
        renderPage({reads: [settingsAnswer({fileBacked: false, notificationStatus: 'MAIL_NOT_CONFIGURED',
            warnings: [{field: 'rootLogin', code: 'DENY_IGNORED', message: 'rootLogin = deny is ignored'}]})]});
        await loaded();

        const panel = sel('jahia-sudo-settings-warnings');
        expect(within(panel).getByRole('heading', {level: 2})).toHaveTextContent('Warnings about the settings in use');
        expect(panel).toHaveTextContent('Warning: no file of karaf/etc holds these settings');
        expect(panel).toHaveTextContent('Warning: Direct login of the root account: Deny is ignored');
        expect(sel('jahia-sudo-settings-mail-status')).toHaveTextContent('Warning: no mail can be sent');
    });

    it('warns at the top when this server cannot hear the other servers of its cluster', async () => {
        renderPage({reads: [settingsAnswer({clusterState: 'UNAVAILABLE'})]});
        await loaded();

        expect(sel('jahia-sudo-settings-cluster-state')).toHaveTextContent('Warning: this server cannot hear the' +
            ' other servers of the cluster. It grants and honours no elevation until it hears them again.');
        expect(sel('jahia-sudo-settings-cluster-state')).toHaveAttribute('data-root-login', 'allowed');
    });

    it('says loudly that deny with no allowed address opens the login of root while the cluster cannot be heard', async () => {
        renderPage({reads: [settingsAnswer({clusterState: 'UNAVAILABLE', rootLogin: 'deny', allowedIps: [],
            rootLoginWhileUnavailable: 'open-while-unavailable'})]});
        await loaded();

        const line = sel('jahia-sudo-settings-cluster-state');
        expect(line).toHaveTextContent('Warning: this server cannot hear the other servers of the cluster. It' +
            ' grants and honours no elevation until it hears them again. Deny is ignored meanwhile: root can sign' +
            ' in directly on this server from any address.');
        expect(line).toHaveAttribute('data-root-login', 'open-while-unavailable');
    });

    it('says that deny with allowed addresses is kept while the cluster cannot be heard', async () => {
        renderPage({reads: [settingsAnswer({clusterState: 'UNAVAILABLE', rootLogin: 'deny',
            rootLoginWhileUnavailable: 'deny-kept'})]});
        await loaded();

        const line = sel('jahia-sudo-settings-cluster-state');
        expect(line).toHaveTextContent('It grants and honours no elevation until it hears them again. Deny is kept:' +
            ' root can still sign in directly only from the allowed addresses.');
        expect(line).toHaveAttribute('data-root-login', 'deny-kept');
    });

    it('says what the server does with the login of root, not what the page guesses from the file', async () => {
        // The file holds an allow-list that the module refuses: the server keeps deny, with no allowed address.
        renderPage({reads: [settingsAnswer({clusterState: 'UNAVAILABLE', rootLogin: 'deny', allowedIps: [],
            rootLoginWhileUnavailable: 'deny-kept'})]});
        await loaded();

        expect(sel('jahia-sudo-settings-cluster-state')).toHaveAttribute('data-root-login', 'deny-kept');
    });

    it('warns at the top while this server waits for the other servers of its cluster', async () => {
        renderPage({reads: [settingsAnswer({clusterState: 'STARTING'})]});
        await loaded();

        expect(sel('jahia-sudo-settings-warnings')).toHaveTextContent('Warning: this server waits for the other' +
            ' servers of the cluster. It honours no elevation yet.');
    });

    it('says plainly that the user lacks the permission, and shows no setting', async () => {
        renderPage({reads: [denied()]});

        expect(await screen.findByRole('alert')).toHaveTextContent('You do not have the permission');
        expect(screen.queryByLabelText('Users')).not.toBeInTheDocument();
    });
});

describe('SettingsPage - the layout of the server administration', () => {
    it('puts the only heading of level 1 and the actions in the header, and each section in a panel', async () => {
        renderPage();
        await loaded();

        const header = screen.getByRole('heading', {level: 1}).closest('header');
        expect(screen.getAllByRole('heading', {level: 1})).toHaveLength(1);
        expect(within(header).getByRole('button', {name: 'Save the settings'})).toBe(saveButton());
        expect(within(header).getByRole('button', {name: 'Undo my changes'})).toBeInTheDocument();
        expect(saveButton()).toHaveAttribute('form', 'jahia-sudo-settings-form');
        expect(document.getElementById('jahia-sudo-settings-form').tagName).toBe('FORM');
        screen.getAllByRole('heading', {level: 2}).forEach(heading => {
            expect(heading).toHaveAttribute('data-variant', 'heading');
            expect(heading.closest('[data-paper]')).not.toBeNull();
        });
    });

    it('gives the body size of Moonstone to every label, legend and help, and the big size to every field', async () => {
        renderPage();
        await loaded();

        const page = document.querySelector('[data-layout="content"]');
        const texts = [...page.querySelectorAll('label, legend:not([class*="visuallyHidden"]), p, [role="radiogroup"] > span')];
        expect(texts.length).toBeGreaterThan(20);
        texts.forEach(text => {
            const isRuleLegend = text.tagName === 'LEGEND' && text.closest('[data-sel-role="jahia-sudo-settings-rule"]');
            expect(text).toHaveAttribute('data-variant', isRuleLegend ? 'subheading' : 'body');
        });
        page.querySelectorAll('input:not([type])').forEach(input => expect(input).toHaveAttribute('data-size', 'big'));
    });

    // The save button of the header belongs to the form through its attribute form: it is the default
    // button of the form, so that the browser submits the form on Enter in a field. user-event looks
    // for that button inside the form only, so this test submits the form as the browser does.
    it('saves when the form is submitted, as Enter in a field does through the save button of the header', async () => {
        const {user, calls} = renderPage({reads: [settingsAnswer(), settingsAnswer({maxAttempts: 5, revision: 'rev-2'})],
            saves: [saveAnswer('SAVED')]});
        await loaded();
        const form = document.getElementById('jahia-sudo-settings-form');
        expect([...form.elements]).toContain(saveButton());

        await user.clear(field('Failed proofs allowed'));
        await user.type(field('Failed proofs allowed'), '5');
        fireEvent.submit(form);

        await waitFor(() => expect(calls).toHaveBeenCalledTimes(1));
    });

    it('puts the invalid state of a group of choices on the group, not on each choice', async () => {
        const {user} = renderPage({saves: [saveAnswer('INVALID',
            {success: false, fieldErrors: [{field: 'rootLogin', code: 'INVALID_VALUE', message: 'rootLogin is wrong'}]})]});
        await loaded();

        await user.clear(field('Failed proofs allowed'));
        await user.type(field('Failed proofs allowed'), '5');
        await user.click(saveButton());

        const group = await screen.findByRole('radiogroup', {name: 'Direct login of the root account'});
        await waitFor(() => expect(group).toHaveAttribute('aria-invalid', 'true'));
        expect(group).toHaveAccessibleDescription(/rootLogin is wrong/);
        within(group).getAllByRole('radio').forEach(radio => expect(radio).not.toHaveAttribute('aria-invalid'));
    });
});

describe('SettingsPage - saving', () => {
    it('keeps the save disabled until something changes, and says that a save ends every elevation', async () => {
        const {user} = renderPage();
        await loaded();

        expect(saveButton()).toBeDisabled();
        expect(saveButton()).toHaveAccessibleDescription(/Saving ends every elevation/);
        await user.clear(field('Failed proofs allowed'));
        await user.type(field('Failed proofs allowed'), '5');
        expect(saveButton()).toBeEnabled();
    });

    it('sends every key with the revision that it read, then shows the success and the new values', async () => {
        const {calls, user} = renderPage({
            reads: [settingsAnswer(), settingsAnswer({maxAttempts: 5, revision: 'rev-2'})],
            saves: [saveAnswer('SAVED')]
        });
        await loaded();

        await user.clear(field('Failed proofs allowed'));
        await user.type(field('Failed proofs allowed'), '5');
        await user.click(saveButton());

        await waitFor(() => expect(sel('jahia-sudo-settings-message')).toHaveAttribute('data-type', 'saved'));
        expect(sel('jahia-sudo-settings-message')).toHaveTextContent('Success: the settings are saved');
        expect(sel('jahia-sudo-settings-message')).toHaveFocus();
        expect(sel('jahia-sudo-settings-message')).toHaveRole('status');
        expect(calls).toHaveBeenCalledWith(expect.objectContaining({
            revision: 'rev-1', confirmRootLoginDeny: false, confirmNoRule: false,
            settings: expect.objectContaining({maxAttempts: 5, durationSeconds: 900, allowedIps: ['127.0.0.1', '::1']})
        }));
        expect(field('Failed proofs allowed')).toHaveValue('5');
        expect(saveButton()).toBeDisabled();
    });

    it('refuses a number that is not whole without asking the server, and moves the focus to it', async () => {
        const {calls, user} = renderPage();
        await loaded();

        await user.clear(field('Duration of an elevation (seconds)'));
        await user.type(field('Duration of an elevation (seconds)'), 'ten');
        await user.click(saveButton());

        const duration = field('Duration of an elevation (seconds)');
        expect(duration).toHaveFocus();
        expect(duration).toHaveAttribute('aria-invalid', 'true');
        expect(duration).toHaveAccessibleDescription(/Enter a whole number/);
        expect(screen.getByRole('alert')).toHaveTextContent('Nothing was saved. 1 field needs a change');
        expect(calls).not.toHaveBeenCalled();
    });

    it('shows each refusal of the server next to its field, with a summary that links to it', async () => {
        const {user} = renderPage({saves: [saveAnswer('INVALID', {fieldErrors: [
            {field: 'elevation.durationSeconds', code: 'OUT_OF_RANGE', message: '\'elevation.durationSeconds\' = 5'},
            {field: 'rules.0.users', code: 'INVALID_USER', message: '\'x|y\' is not a valid user'}
        ]})]});
        await loaded();

        await user.clear(field('Duration of an elevation (seconds)'));
        await user.type(field('Duration of an elevation (seconds)'), '5');
        await user.click(saveButton());

        const duration = field('Duration of an elevation (seconds)');
        await waitFor(() => expect(duration).toHaveFocus());
        expect(duration).toHaveAccessibleDescription(/This number is outside the allowed range/);
        expect(field('Users')).toHaveAccessibleDescription(/A user name or path is not valid/);
        const summary = sel('jahia-sudo-settings-error-summary');
        expect(summary).toHaveAttribute('role', 'alert');
        await user.click(within(summary).getByRole('link', {name: /Rule 1 \(admins\), Users/}));
        expect(field('Users')).toHaveFocus();
    });

    it('asks to confirm deny in plain words, and saves with the confirmation', async () => {
        const {calls, user} = renderPage({
            reads: [settingsAnswer(), settingsAnswer({rootLogin: 'deny', revision: 'rev-2'})],
            saves: [saveAnswer('CONFIRMATION_REQUIRED', {confirmations: ['ROOT_LOGIN_DENY']}), saveAnswer('SAVED')]
        });
        await loaded();

        await user.click(screen.getByRole('radio', {name: 'Deny'}));
        await user.click(saveButton());

        const dialog = await screen.findByRole('dialog');
        expect(dialog).toHaveAccessibleName('Deny the direct login of root?');
        expect(dialog).toHaveAccessibleDescription(/nobody can sign in as root any more/);
        await user.click(within(dialog).getByRole('button', {name: 'Deny the login of root and save'}));

        await waitFor(() => expect(sel('jahia-sudo-settings-message')).toHaveAttribute('data-type', 'saved'));
        expect(calls).toHaveBeenCalledTimes(2);
        expect(calls.mock.calls[1][0]).toMatchObject({confirmRootLoginDeny: true, confirmNoRule: false});
    });

    it('asks to confirm another address for the allowed addresses of root, says why, and saves with it', async () => {
        const denyWithAddresses = {rootLogin: 'deny', allowedIps: ['10.0.0.0/24'], clientIpHeader: 'X-Real-IP'};
        const {calls, user} = renderPage({
            reads: [settingsAnswer(denyWithAddresses), settingsAnswer({...denyWithAddresses, clientIpHeader: '',
                revision: 'rev-2'})],
            saves: [saveAnswer('CONFIRMATION_REQUIRED', {confirmations: ['CLIENT_ADDRESS']}), saveAnswer('SAVED')]
        });
        await loaded();

        await user.clear(field('Header with the address of a client'));
        await user.click(saveButton());

        const dialog = await screen.findByRole('dialog');
        expect(dialog).toHaveAccessibleName('Compare the allowed addresses of root with another address?');
        expect(dialog).toHaveAccessibleDescription(/it changes which address the allow-list is compared with/);
        expect(dialog).toHaveAccessibleDescription(/After the save, the allow-list is compared with the address of the network peer\./);
        // The Modal of Moonstone moves the focus into the dialog: the Cypress test of the page checks it.
        expect(calls.mock.calls[0][0]).toMatchObject({confirmClientAddress: false});
        await user.click(within(dialog).getByRole('button', {name: 'Use the new address and save'}));

        await waitFor(() => expect(sel('jahia-sudo-settings-message')).toHaveAttribute('data-type', 'saved'));
        expect(calls.mock.calls[1][0]).toMatchObject({confirmClientAddress: true, confirmRootLoginDeny: false});
    });

    it('saves nothing when the user goes back from a confirmation', async () => {
        const {calls, user} = renderPage({saves: [saveAnswer('CONFIRMATION_REQUIRED', {confirmations: ['NO_RULE']})]});
        await loaded();

        await user.click(screen.getByRole('button', {name: 'Remove rule 1: admins'}));
        await user.click(saveButton());
        const dialog = await screen.findByRole('dialog');
        expect(dialog).toHaveAccessibleName('Save with no rule?');
        await user.click(within(dialog).getByRole('button', {name: 'Go back'}));

        expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
        expect(calls).toHaveBeenCalledTimes(1);
        expect(saveButton()).toHaveFocus();
    });

    it('forgets a confirmation once the user edits the form again', async () => {
        const {calls, user} = renderPage({saves: [
            saveAnswer('CONFIRMATION_REQUIRED', {confirmations: ['NO_RULE']}),
            saveAnswer('FAILED'),
            saveAnswer('CONFIRMATION_REQUIRED', {confirmations: ['NO_RULE']})
        ]});
        await loaded();

        await user.click(screen.getByRole('button', {name: 'Remove rule 1: admins'}));
        await user.click(saveButton());
        await user.click(within(await screen.findByRole('dialog')).getByRole('button', {name: 'Save with no rule'}));
        await waitFor(() => expect(sel('jahia-sudo-settings-message')).toHaveAttribute('data-type', 'failed'));
        await user.clear(field('Failed proofs allowed'));
        await user.type(field('Failed proofs allowed'), '4');
        await user.click(saveButton());

        await screen.findByRole('dialog');
        expect(calls.mock.calls.map(call => call[0].confirmNoRule)).toEqual([false, true, false]);
    });

    it('freezes the fields while a save runs', async () => {
        const {user} = renderPage({saves: [{...saveAnswer('FAILED'), delay: 200}]});
        await loaded();

        await user.click(field('Elevation is switched on'));
        await user.click(saveButton());

        expect(field('Users')).toBeDisabled();
        expect(screen.getByRole('button', {name: 'Saving…'})).toBeDisabled();
        await waitFor(() => expect(field('Users')).toBeEnabled());
    });

    it('offers to load the settings again after a conflict', async () => {
        const {user} = renderPage({
            reads: [settingsAnswer(), settingsAnswer({maxAttempts: 7, revision: 'rev-3'})],
            saves: [saveAnswer('CONFLICT')]
        });
        await loaded();

        await user.clear(field('Failed proofs allowed'));
        await user.type(field('Failed proofs allowed'), '5');
        await user.click(saveButton());

        const message = await screen.findByRole('alert');
        expect(message).toHaveTextContent('Not saved: someone changed the settings');
        await user.click(within(message).getByRole('button', {name: 'Load the settings again'}));
        await waitFor(() => expect(field('Failed proofs allowed')).toHaveValue('7'));
        expect(sel('jahia-sudo-settings-message')).toHaveAttribute('data-type', 'reloaded');
    });

    it('offers a reload of the page when the save took the access away', async () => {
        const {user} = renderPage({reads: [settingsAnswer(), denied()], saves: [saveAnswer('SAVED')]});
        await loaded();

        await user.click(field('Elevation is switched on'));
        await user.click(saveButton());

        await waitFor(() => expect(sel('jahia-sudo-settings-message')).toHaveAttribute('data-type', 'accessLost'));
        expect(sel('jahia-sudo-settings-message')).toHaveTextContent('the save ended your elevation');
        await user.click(screen.getByRole('button', {name: 'Reload the page'}));
        expect(reloadPage).toHaveBeenCalledTimes(1);
    });

    it('says that nothing changed when the server holds the values already, or that a save failed', async () => {
        const {user} = renderPage({reads: [settingsAnswer(), settingsAnswer()],
            saves: [saveAnswer('UNCHANGED'), saveAnswer('FAILED')]});
        await loaded();

        await user.click(field('Elevation is switched on'));
        await user.click(saveButton());
        await waitFor(() => expect(sel('jahia-sudo-settings-message')).toHaveAttribute('data-type', 'unchanged'));

        await user.click(field('Elevation is switched on'));
        await user.click(saveButton());
        await waitFor(() => expect(sel('jahia-sudo-settings-message')).toHaveAttribute('data-type', 'failed'));
        expect(screen.getByRole('alert')).toHaveTextContent('Not saved: the server could not write the settings');
    });

    it('undoes the changes of the user', async () => {
        const {user} = renderPage();
        await loaded();

        await user.clear(field('Users'));
        await user.click(screen.getByRole('button', {name: 'Undo my changes'}));

        expect(field('Users')).toHaveValue('alice, bob');
        expect(saveButton()).toBeDisabled();
    });
});

describe('SettingsPage - a value of the file that the module refuses', () => {
    const emptyTarget = () => settingsAnswer({
        rules: [{id: 'ops', users: ['alice'], groups: [], target: '', proofs: ['password']}],
        warnings: [{field: 'rule.ops.target', code: 'INVALID_TARGET', message: 'Rule \'ops\' has an empty target',
            advisory: false}],
        emptyKeys: ['rule.ops.target']
    });

    it('shows an empty target as empty, with its error at once, and never says that empty means root', async () => {
        renderPage({reads: [emptyTarget()]});
        await loaded();

        const target = field('Account to act as');
        expect(target).toHaveValue('');
        expect(target).toHaveAttribute('aria-invalid', 'true');
        expect(target).toHaveAccessibleDescription(/The file holds this key with an empty value/);
        expect(target).toHaveAccessibleDescription(/Required/);
        expect(document.body).not.toHaveTextContent(/Empty for root/);
    });

    it('starts a new rule with root and the password, written in its fields', async () => {
        const {user} = renderPage();
        await loaded();

        await user.click(screen.getByRole('button', {name: 'Add a rule'}));

        expect(screen.getAllByLabelText('Account to act as')[1]).toHaveValue('root');
        expect(screen.getAllByLabelText('Accepted proofs')[1]).toHaveValue('password');
    });

    it('removes an empty header only when the user asks for it, and sends that choice', async () => {
        const {calls, user} = renderPage({
            reads: [settingsAnswer({emptyKeys: ['rootLogin.clientIpHeader']}), settingsAnswer({revision: 'rev-2'})],
            saves: [saveAnswer('SAVED')]
        });
        await loaded();
        expect(field('Header with the address of a client')).toHaveAttribute('aria-invalid', 'true');

        await user.click(screen.getByRole('checkbox', {name: /Remove the key rootLogin.clientIpHeader/}));
        await user.click(saveButton());

        await waitFor(() => expect(sel('jahia-sudo-settings-message')).toHaveAttribute('data-type', 'saved'));
        expect(calls).toHaveBeenCalledWith(expect.objectContaining({removeKeys: ['rootLogin.clientIpHeader']}));
    });

    it('sends no key to remove when the user did not ask', async () => {
        const {calls, user} = renderPage({reads: [settingsAnswer()], saves: [saveAnswer('INVALID')]});
        await loaded();

        await user.clear(field('Failed proofs allowed'));
        await user.type(field('Failed proofs allowed'), '5');
        await user.click(saveButton());

        await waitFor(() => expect(calls).toHaveBeenCalled());
        expect(calls).toHaveBeenCalledWith(expect.objectContaining({removeKeys: []}));
        expect(screen.queryByRole('checkbox', {name: /Remove the key/})).not.toBeInTheDocument();
    });
});

describe('SettingsPage - the list of rules with the keyboard', () => {
    it('gives the focus to the identifier of a new rule, and announces it', async () => {
        const {user} = renderPage();
        await loaded();

        sel('jahia-sudo-settings-rule-add').focus();
        await user.keyboard('{Enter}');

        const rules = document.querySelectorAll('[data-sel-role="jahia-sudo-settings-rule"]');
        expect(rules).toHaveLength(2);
        expect(within(rules[1]).getByLabelText('Identifier')).toHaveFocus();
        expect(screen.getByText('A new rule is added at the end of the list.')).toHaveRole('status');
    });

    it('moves the focus to the add button when the last rule is removed, and announces it', async () => {
        const {user} = renderPage();
        await loaded();

        screen.getByRole('button', {name: 'Remove rule 1: admins'}).focus();
        await user.keyboard('{Enter}');

        expect(sel('jahia-sudo-settings-rule-add')).toHaveFocus();
        expect(screen.getByText('Rule 1, admins, is removed.')).toHaveRole('status');
        expect(sel('jahia-sudo-settings-no-rule')).toHaveTextContent('Warning: there is no rule');
    });

    it('names each rule by its number and identifier', async () => {
        const {user} = renderPage();
        await loaded();

        expect(screen.getByRole('group', {name: 'Rule 1: admins'})).toBeInTheDocument();
        await user.click(screen.getByRole('button', {name: 'Add a rule'}));
        expect(screen.getByRole('group', {name: 'Rule 2: no identifier yet'})).toBeInTheDocument();
    });
});
