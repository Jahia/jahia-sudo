import {createUser, deleteUser, grantRoles} from '@jahia/cypress';
import {
    ADDRESS_INSIDE,
    CLIENT_ADDRESS_HEADER,
    configureSudo,
    graphql,
    resetSudo,
    USER_PASSWORD,
    withRootHelpers
} from './utils/sudo';
import {
    auditLines,
    postSettings,
    readSettings,
    readSudoFile,
    SaveResult,
    serverRole,
    Settings,
    SettingsInput,
    SETTINGS_PAGE,
    SETTINGS_PERMISSION
} from './utils/settings';

/** A user whose role holds the permission of the page and the access to the administration. */
const EDITOR = 'sudo-e2e-input-editor';
const EDITOR_ROLE = 'sudo-e2e-input-editor';
/** A user with no role. */
const PLAIN = 'sudo-e2e-input-plain';
const PATIENCE = {timeout: 30000};
const OTHER_HEADER = 'X-Sudo-E2E-Other';
/** One more item than a list of the API may hold. */
const TOO_MANY = 1001;
const DIALOG = 'jahia-sudo-settings-dialog-CLIENT_ADDRESS';

/**
 * Root is denied outside one address, as the client address header gives it. No rule gives root,
 * so the module ignores deny: a spec that changes the header never locks root out of the stack.
 */
const DENY_WITH_AN_ADDRESS: Record<string, string> = {
    enabled: 'true',
    rootLogin: 'deny',
    'rootLogin.allowedIps': ADDRESS_INSIDE,
    'rootLogin.clientIpHeader': CLIENT_ADDRESS_HEADER,
    'elevation.durationSeconds': '900',
    'rule.deployers.users': 'sudo-e2e-deployer',
    'rule.deployers.target': 'sudo-e2e-deploy-account'
};

const MUTATION_SAVE_WITH_REMOVALS = `mutation ($settings: InputSudoSettingsForm!, $revision: String!, $removeKeys: [String]) {
    sudo { saveSettings(settings: $settings, revision: $revision, removeKeys: $removeKeys) {
        success status fieldErrors { field code }
    } }
}`;

interface RawBody {
    data?: {sudo?: {saveSettings?: SaveResult | null} | null} | null;
    errors?: Array<{message: string}>;
}

const sel = (role: string): string => `[data-sel-role="${role}"]`;

/** The fields that a save always needs; the API keeps the stored value of every other field. */
const requiredOf = (settings: Settings): Partial<SettingsInput> => ({
    enabled: settings.enabled,
    rootLogin: settings.rootLogin,
    trustContainerAddress: settings.trustContainerAddress,
    notifyOnConfigChange: settings.notifyOnConfigChange
});

/** Sends a save with only some fields, and the keys to remove. */
const rawSave = (
    settings: Record<string, unknown>,
    revision: string,
    removeKeys: unknown[] | null = null
): Cypress.Chainable<Cypress.Response<RawBody>> =>
    graphql(MUTATION_SAVE_WITH_REMOVALS, {settings, revision, removeKeys}) as unknown as Cypress.Chainable<
        Cypress.Response<RawBody>
    >;

/** Sends a save of some fields, with the given confirmations, and returns its result. */
const savePart = (part: Partial<SettingsInput>, confirmClientAddress = false): Cypress.Chainable<SaveResult> =>
    readSettings().then(settings =>
        postSettings({...requiredOf(settings), ...part} as SettingsInput, settings.revision, {
            confirmClientAddress
        }).then(response => {
            expect(response.body.errors, 'errors of the save').to.eq(undefined);
            return response.body.data.sudo.saveSettings;
        })
    );

/** Checks that a save that cannot be read is refused as INVALID, with the name of its list. */
const expectInvalidInput = (response: Cypress.Response<RawBody>, field: string): void => {
    expect(response.body.errors, `errors of the save with ${field}`).to.eq(undefined);
    const result = response.body.data.sudo.saveSettings;
    expect(result.status, `status of the save with ${field}`).to.eq('INVALID');
    expect(result.fieldErrors.map(error => `${error.field} ${error.code}`)).to.deep.eq([`${field} INVALID_INPUT`]);
};

/** Checks that the API refuses the save, before it reads the arguments. */
const expectDenied = (response: Cypress.Response<RawBody>, what: string): void => {
    const messages = (response.body.errors ?? []).map(error => error.message).join(' | ');
    expect(messages, `refusal of ${what}`).to.match(/denied/i);
    expect(response.body.data?.sudo?.saveSettings ?? null, `result of ${what}`).to.eq(null);
};

/** Saves the page, and checks the dialog of the address with the address that the save would compare. */
const expectTheDialogOfTheAddress = (address: string): void => {
    cy.get(sel('jahia-sudo-settings-save')).click();
    cy.get(sel(DIALOG), PATIENCE).should('be.visible');
    cy.get('[role="dialog"]')
        .filter(':visible')
        .then(dialog => {
            const text = Cypress.$(`#${dialog.attr('aria-describedby')}`).text();
            expect(text, 'description of the dialog').to.contain(
                `After the save, the allow-list is compared with ${address}.`
            );
        });
};

const expectTheFileKept = (): void => {
    readSudoFile().then(file => {
        expect(file.values['rootLogin.clientIpHeader'], 'header in the file').to.eq(CLIENT_ADDRESS_HEADER);
        expect(file.values['rootLogin.allowedIps'], 'allowed addresses in the file').to.eq(ADDRESS_INSIDE);
        expect(file.values['rule.deployers.users'], 'rule in the file').to.eq('sudo-e2e-deployer');
    });
};

describe('Sudo for Jahia - the arguments of a save of the settings', () => {
    before(() => {
        resetSudo();
        serverRole('create', EDITOR_ROLE, [SETTINGS_PERMISSION, 'administrationAccess']);
        withRootHelpers(() => {
            [EDITOR, PLAIN].forEach(user => {
                deleteUser(user);
                createUser(user, USER_PASSWORD);
            });
            grantRoles('/', [EDITOR_ROLE], EDITOR, 'USER');
        });
    });

    beforeEach(() => {
        cy.clearCookies();
        configureSudo(DENY_WITH_AN_ADDRESS).then(output => expect(output).to.contain('RULES=1'));
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        withRootHelpers(() => [EDITOR, PLAIN].forEach(user => deleteUser(user)));
        serverRole('remove', EDITOR_ROLE);
    });

    it('refuses any argument to a user without the permission, before it reads the arguments', () => {
        const audit = `SETTINGS_SAVE_REFUSED reason=FORBIDDEN user=${PLAIN} `;
        auditLines(audit).then(before => cy.wrap(before.count).as('auditCount'));
        cy.login(PLAIN, USER_PASSWORD);
        const required = {enabled: true, rootLogin: 'deny', trustContainerAddress: false, notifyOnConfigChange: true};

        rawSave(required, 'any', [null]).then(response => expectDenied(response, 'a null key to remove'));
        rawSave({...required, rules: [null]}, 'any').then(response => expectDenied(response, 'a null rule'));
        rawSave({...required, allowedIps: Array(TOO_MANY).fill(ADDRESS_INSIDE)}, 'any').then(response =>
            expectDenied(response, 'a list too long')
        );

        cy.get<number>('@auditCount').then(countBefore =>
            auditLines(audit).then(after => expect(after.count, 'audit lines of the refusals').to.eq(countBefore + 3))
        );
        expectTheFileKept();
    });

    it('answers INVALID with the name of the list to a user with the permission', () => {
        cy.login(EDITOR, USER_PASSWORD);
        readSettings().then(settings => {
            const required = requiredOf(settings);
            const rule = {id: 'deployers', users: [null], groups: [], target: 'root', proofs: ['password']};
            rawSave(required, settings.revision, [null]).then(response => expectInvalidInput(response, 'removeKeys'));
            rawSave({...required, rules: [null]}, settings.revision).then(response =>
                expectInvalidInput(response, 'rules.0')
            );
            rawSave({...required, rules: [rule]}, settings.revision).then(response =>
                expectInvalidInput(response, 'rules.0.users')
            );
            rawSave({...required, allowedIps: Array(TOO_MANY).fill(ADDRESS_INSIDE)}, settings.revision).then(response =>
                expectInvalidInput(response, 'allowedIps')
            );
        });
        expectTheFileKept();
    });

    it('keeps the stored value of a field that the request omits', () => {
        cy.login(EDITOR, USER_PASSWORD);
        savePart({durationSeconds: 600}).then(result => expect(result.status, 'status of the save').to.eq('SAVED'));

        readSudoFile().then(file => expect(file.values['elevation.durationSeconds']).to.eq('600'));
        expectTheFileKept();
    });

    it('asks to confirm a change or a removal of the header that the allow-list is compared with', () => {
        cy.login(EDITOR, USER_PASSWORD);
        savePart({clientIpHeader: OTHER_HEADER}).then(result => {
            expect(result.status, 'status of a change of the header').to.eq('CONFIRMATION_REQUIRED');
            expect(result.confirmations).to.deep.eq(['CLIENT_ADDRESS']);
        });
        savePart({clientIpHeader: null as unknown as string}).then(result => {
            expect(result.status, 'status of a removal of the header').to.eq('CONFIRMATION_REQUIRED');
            expect(result.confirmations).to.deep.eq(['CLIENT_ADDRESS']);
        });
        savePart({clientIpPosition: '2'}).then(result => {
            expect(result.status, 'status of a change of the position').to.eq('CONFIRMATION_REQUIRED');
            expect(result.confirmations).to.deep.eq(['CLIENT_ADDRESS']);
        });
        expectTheFileKept();

        savePart({clientIpHeader: OTHER_HEADER}, true).then(result =>
            expect(result.status, 'status of a confirmed change').to.eq('SAVED')
        );
        readSudoFile().then(file => expect(file.values['rootLogin.clientIpHeader']).to.eq(OTHER_HEADER));
    });

    it('asks on the page when an empty header is removed, which compares the peer instead of no address', () => {
        configureSudo({...DENY_WITH_AN_ADDRESS, 'rootLogin.clientIpHeader': ''});
        cy.login(EDITOR, USER_PASSWORD);
        cy.visit(SETTINGS_PAGE);
        cy.get(sel('jahia-sudo-settings-clientIpHeader-remove'), PATIENCE).check();

        expectTheDialogOfTheAddress('the address of the network peer');
        cy.get(sel('jahia-sudo-settings-dialog-confirm')).click();
        cy.get(sel('jahia-sudo-settings-message'), PATIENCE).should('have.attr', 'data-type', 'saved');
        readSudoFile().then(file => expect(file.values).not.to.have.property('rootLogin.clientIpHeader'));
    });

    it('asks on the page when a position is typed over an empty one, which compares an address of the header', () => {
        configureSudo({...DENY_WITH_AN_ADDRESS, 'rootLogin.clientIpPosition': ''});
        cy.login(EDITOR, USER_PASSWORD);
        cy.visit(SETTINGS_PAGE);
        cy.get('#jahia-sudo-settings-clientIpPosition', PATIENCE).type('last');

        expectTheDialogOfTheAddress(`the last address of the header ${CLIENT_ADDRESS_HEADER}`);
        cy.get(sel('jahia-sudo-settings-dialog-cancel')).click();
        readSudoFile().then(file =>
            expect(file.values['rootLogin.clientIpPosition'], 'position in the file').to.eq('')
        );
    });

    it('refuses an allowed address that the module refuses, as an error of its field', () => {
        cy.login(EDITOR, USER_PASSWORD);
        cy.visit(SETTINGS_PAGE);
        cy.get('#jahia-sudo-settings-allowedIps', PATIENCE).type(', 10.0.0.300');
        cy.get(sel('jahia-sudo-settings-save')).click();

        cy.get(sel('jahia-sudo-settings-error-summary'), PATIENCE).should('contain', 'Nothing was saved');
        cy.get('#jahia-sudo-settings-allowedIps').should('have.attr', 'aria-invalid', 'true');
        cy.get('#jahia-sudo-settings-allowedIps-error').should(
            'contain.text',
            'An address is not a valid IP address or CIDR block.'
        );
        expectTheFileKept();
    });

    it('asks on the page in an accessible dialog that holds the focus, and saves on confirm', () => {
        cy.login(EDITOR, USER_PASSWORD);
        cy.visit(SETTINGS_PAGE);
        cy.get(sel('jahia-sudo-settings'), PATIENCE).should('be.visible');
        cy.get('#jahia-sudo-settings-clientIpHeader', PATIENCE).clear();
        cy.get('#jahia-sudo-settings-clientIpHeader').type(OTHER_HEADER);
        cy.get(sel('jahia-sudo-settings-save')).click();

        cy.get(sel(DIALOG), PATIENCE).should('be.visible');
        cy.get('[role="dialog"]')
            .filter(':visible')
            .should('have.length', 1)
            .then(dialog => {
                const title = Cypress.$(`#${dialog.attr('aria-labelledby')}`).text();
                const text = Cypress.$(`#${dialog.attr('aria-describedby')}`).text();
                expect(title, 'name of the dialog').to.eq(
                    'Compare the allowed addresses of root with another address?'
                );
                expect(text, 'description of the dialog').to.contain(
                    'it changes which address the allow-list is compared with'
                );
            });
        cy.focused().then(focused =>
            expect(focused.closest('[role="dialog"]').length, 'focus inside the dialog').to.eq(1)
        );
        cy.get(sel('jahia-sudo-settings-dialog-cancel')).should('have.text', 'Go back');
        cy.get(sel('jahia-sudo-settings-dialog-confirm')).should('have.text', 'Use the new address and save');

        cy.get(sel('jahia-sudo-settings-dialog-cancel')).click();
        cy.get(sel(DIALOG)).should('not.exist');
        expectTheFileKept();

        cy.get(sel('jahia-sudo-settings-save')).click();
        cy.get(sel('jahia-sudo-settings-dialog-confirm'), PATIENCE).click();
        cy.get(sel('jahia-sudo-settings-message'), PATIENCE).should('have.attr', 'data-type', 'saved');
        readSudoFile().then(file => expect(file.values['rootLogin.clientIpHeader']).to.eq(OTHER_HEADER));
    });
});
