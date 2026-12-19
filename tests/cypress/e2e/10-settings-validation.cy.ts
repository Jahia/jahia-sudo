import {createUser, deleteUser, grantRoles} from '@jahia/cypress';
import {configureSudo, resetSudo, sudoState, USER_PASSWORD, withRootHelpers} from './utils/sudo';
import {
    auditLines,
    editSudoFile,
    readSettings,
    readSudoFile,
    saveSettings,
    serverRole,
    Settings,
    SETTINGS_PAGE,
    SETTINGS_PERMISSION,
    toInput
} from './utils/settings';

/**
 * A user whose role holds the permission of the page and the access to the administration: the
 * checks of the API and of the page are not for root only.
 */
const EDITOR = 'sudo-e2e-validation-editor';
const EDITOR_ROLE = 'sudo-e2e-validation-editor';
const INVALID_SAVE = `SETTINGS_SAVE_REFUSED reason=INVALID user=${EDITOR}`;
const PATIENCE = {timeout: 30000};
/**
 * The rule does not give root: deny is then ignored, so a spec that confirms deny never locks root
 * out of the stack.
 */
const RULES: Record<string, string> = {
    enabled: 'true',
    rootLogin: 'allow',
    'elevation.durationSeconds': '900',
    'rule.deployers.users': 'sudo-e2e-deployer',
    'rule.deployers.target': 'sudo-e2e-deploy-account'
};

/** @returns the placeholder ${name} that Felix FileInstall resolves when it reads the file */
const placeholder = (name: string): string => ['$', '{', name, '}'].join('');

const sel = (role: string): string => `[data-sel-role="${role}"]`;

/** A line that the audit logger wrote, not a line of another logger that quotes it, such as the result of a script. */
const AUDIT_LOGGER_LINE = /^\S+ \S+: \w+\s+\[[^\]]*\] org\.jahia\.community\.sudo\.audit: /;

/** @returns the number of lines of the audit logger, among the last ones of the log, that hold the text */
const auditCount = (text: string): Cypress.Chainable<number> =>
    auditLines(text).then(result => result.lines.filter(line => AUDIT_LOGGER_LINE.test(line)).length);

const openThePage = (): void => {
    cy.login();
    cy.visit(SETTINGS_PAGE);
    cy.get(sel('jahia-sudo-settings'), PATIENCE).should('be.visible');
};

describe('Sudo for Jahia - the checks of the page of the settings', () => {
    before(() => {
        resetSudo();
        // The permission administrationAccess lets the editor open the page, and not only call the API.
        serverRole('create', EDITOR_ROLE, [SETTINGS_PERMISSION, 'administrationAccess']);
        withRootHelpers(() => {
            deleteUser(EDITOR);
            createUser(EDITOR, USER_PASSWORD);
            grantRoles('/', [EDITOR_ROLE], EDITOR, 'USER');
        });
    });

    beforeEach(() => {
        cy.clearCookies();
        configureSudo(RULES).then(output => expect(output).to.contain('RULES=1'));
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        withRootHelpers(() => deleteUser(EDITOR));
        serverRole('remove', EDITOR_ROLE);
    });

    it('refuses a duration out of its range next to the field, moves the focus there, and saves nothing', () => {
        openThePage();
        cy.get('#jahia-sudo-settings-durationSeconds').clear();
        cy.get('#jahia-sudo-settings-durationSeconds').type('5');
        cy.get(sel('jahia-sudo-settings-save')).click();

        cy.get(sel('jahia-sudo-settings-error-summary'), PATIENCE)
            .should('have.attr', 'role', 'alert')
            .and('contain', 'Nothing was saved')
            .and('contain', 'Duration of an elevation');
        cy.focused().should('have.attr', 'id', 'jahia-sudo-settings-durationSeconds');
        cy.get('#jahia-sudo-settings-durationSeconds')
            .should('have.attr', 'aria-invalid', 'true')
            .and('have.attr', 'aria-describedby')
            .and('contain', 'jahia-sudo-settings-durationSeconds-error');
        cy.get('#jahia-sudo-settings-durationSeconds-error').should('contain', 'outside the allowed range');
        readSudoFile().then(file => expect(file.values['elevation.durationSeconds']).to.eq('900'));
    });

    it('asks to confirm deny in plain words, saves nothing on cancel, and saves on confirm', () => {
        openThePage();
        cy.get(sel('jahia-sudo-settings-rootLogin-deny')).check();
        cy.get(sel('jahia-sudo-settings-save')).click();

        cy.get(sel('jahia-sudo-settings-dialog-ROOT_LOGIN_DENY'), PATIENCE)
            .should('be.visible')
            .and('contain', 'Deny the direct login of root?')
            .and('contain', 'nobody can sign in as root any more');
        cy.get(sel('jahia-sudo-settings-dialog-cancel')).click();
        cy.get(sel('jahia-sudo-settings-dialog-ROOT_LOGIN_DENY')).should('not.exist');
        readSudoFile().then(file => expect(file.values.rootLogin).to.eq('allow'));

        cy.get(sel('jahia-sudo-settings-save')).click();
        cy.get(sel('jahia-sudo-settings-dialog-confirm'), PATIENCE).click();
        cy.get(sel('jahia-sudo-settings-message'), PATIENCE).should('have.attr', 'data-type', 'saved');
        readSudoFile().then(file => expect(file.values.rootLogin).to.eq('deny'));
        // No rule gives root: the module keeps ignoring deny, and the page says so.
        cy.get(sel('jahia-sudo-settings-warnings')).should('contain', 'Deny is ignored');
    });

    it('refuses an invalid value through the API with the name of its field, for a user who is not root', () => {
        cy.login(EDITOR, USER_PASSWORD);
        auditLines(INVALID_SAVE).then(before => cy.wrap(before.count).as('auditCount'));
        readSettings().as('settings');

        cy.get<Settings>('@settings')
            .then(settings => saveSettings({...toInput(settings), durationSeconds: 5}, settings.revision))
            .then(result => {
                expect(result.success).to.eq(false);
                expect(result.status).to.eq('INVALID');
                expect(result.fieldErrors.map(error => `${error.field} ${error.code}`)).to.deep.eq([
                    'elevation.durationSeconds OUT_OF_RANGE'
                ]);
            });
        cy.get<Settings>('@settings')
            .then(settings => saveSettings({...toInput(settings), rootLogin: 'deny'}, settings.revision))
            .then(result => {
                expect(result.status).to.eq('CONFIRMATION_REQUIRED');
                expect(result.confirmations).to.deep.eq(['ROOT_LOGIN_DENY']);
            });
        cy.get<Settings>('@settings')
            .then(settings => saveSettings({...toInput(settings), rules: []}, settings.revision))
            .then(result => {
                expect(result.status).to.eq('CONFIRMATION_REQUIRED');
                expect(result.confirmations).to.deep.eq(['NO_RULE']);
            });

        readSudoFile().then(file => {
            expect(file.values['elevation.durationSeconds']).to.eq('900');
            expect(file.values.rootLogin).to.eq('allow');
            expect(file.values['rule.deployers.users']).to.eq('sudo-e2e-deployer');
        });
        cy.get<number>('@auditCount').then(countBefore =>
            auditLines(INVALID_SAVE).then(after => {
                expect(after.count).to.be.greaterThan(countBefore);
                expect(after.lines[after.lines.length - 1], 'the audit names the field, never the value').to.contain(
                    'fields=[elevation.durationSeconds:OUT_OF_RANGE]'
                );
            })
        );
    });

    it('refuses a placeholder through the API, and never reads a placeholder of the file as root', () => {
        cy.login(EDITOR, USER_PASSWORD);
        readSettings()
            .then(settings => {
                const rules = settings.rules.map(rule => ({...rule, target: placeholder('nothing')}));
                const allowedIps = [placeholder('env:IPS')];
                return saveSettings({...toInput(settings), rules, allowedIps}, settings.revision);
            })
            .then(result => {
                expect(result.status).to.eq('INVALID');
                expect(result.fieldErrors.map(error => `${error.field} ${error.code}`)).to.deep.eq([
                    'rootLogin.allowedIps PLACEHOLDER',
                    'rules.0.target PLACEHOLDER'
                ]);
            });
        readSudoFile().then(file => expect(file.values['rule.deployers.target']).to.eq('sudo-e2e-deploy-account'));

        // Felix FileInstall resolves an unknown variable to an empty value, which the module refuses.
        // The backslash keeps the Groovy script that edits the file from reading the placeholder.
        editSudoFile('rule.deployers.target', '\\' + placeholder('nothing'));
        sudoState().then(state => expect(state, 'the module skips the rule').to.contain('RULES=0'));
        readSettings().then(settings => {
            expect(settings.rules[0].target).to.eq(placeholder('nothing'));
            expect(settings.warnings.map(warning => `${warning.field} ${warning.code}`)).to.contain(
                'rule.deployers.target PLACEHOLDER'
            );
        });
    });

    it('skips a rule whose target the file leaves empty, instead of reading it as root', () => {
        // Felix FileInstall writes this line for a placeholder whose variable is not set.
        editSudoFile('rule.deployers.target', '');
        sudoState().then(state => expect(state, 'the module skips the rule').to.contain('RULES=0'));
        cy.login(EDITOR, USER_PASSWORD);
        readSettings().then(settings => {
            expect(settings.warnings.map(warning => `${warning.field} ${warning.code}`)).to.contain(
                'rule.deployers.target INVALID_TARGET'
            );
        });
    });

    it('shows an empty target of the file as an error and refuses a save of another field until it gets a value', () => {
        editSudoFile('rule.deployers.target', '');
        sudoState().then(state => expect(state, 'the module skips the rule').to.contain('RULES=0'));
        auditCount(INVALID_SAVE).then(count => cy.wrap(count).as('refusalsBefore'));
        cy.login(EDITOR, USER_PASSWORD);
        cy.visit(SETTINGS_PAGE);
        cy.get(sel('jahia-sudo-settings-rule'), PATIENCE)
            .eq(0)
            .within(() => {
                cy.get('input')
                    .eq(3)
                    .should('have.value', '')
                    .and('have.attr', 'aria-invalid', 'true')
                    .and('have.attr', 'aria-required', 'true');
            });
        cy.contains(sel('jahia-sudo-settings-rule'), 'The file holds this key with an empty value').should('exist');
        cy.get(sel('jahia-sudo-settings')).should('not.contain', 'Empty for root');

        cy.get('#jahia-sudo-settings-durationSeconds').clear();
        cy.get('#jahia-sudo-settings-durationSeconds').type('300');
        cy.get(sel('jahia-sudo-settings-save')).click();
        cy.get(sel('jahia-sudo-settings-error-summary'), PATIENCE).should('contain', 'Nothing was saved');
        readSudoFile().then(file => {
            expect(file.values['rule.deployers.target'], 'the empty target stays as it is').to.eq('');
            expect(file.values['elevation.durationSeconds'], 'the other field is not saved').to.eq('900');
        });
        sudoState().then(state => expect(state, 'the rule never becomes a rule for root').to.contain('RULES=0'));
        cy.get<number>('@refusalsBefore').then(before =>
            auditCount(INVALID_SAVE).then(count => expect(count, 'the refusal is audited once').to.eq(before + 1))
        );

        readSettings()
            .then(settings => {
                expect(settings.rules[0].target, 'the API gives the empty value, not root').to.eq('');
                return saveSettings({...toInput(settings), durationSeconds: 300}, settings.revision);
            })
            .then(result => {
                expect(result.status).to.eq('INVALID');
                expect(result.fieldErrors.map(error => `${error.field} ${error.code}`)).to.include(
                    'rules.0.target INVALID_TARGET'
                );
            });
        readSudoFile().then(file => expect(file.values['rule.deployers.target']).to.eq(''));
    });

    it('removes the key of a field that a save leaves empty, since the module refuses an empty value', () => {
        configureSudo({...RULES, 'rootLogin.allowedIps': '10.0.0.1'}).then(output =>
            expect(output).to.contain('WARNINGS=0')
        );
        cy.login(EDITOR, USER_PASSWORD);
        readSettings()
            .then(settings => saveSettings({...toInput(settings), allowedIps: []}, settings.revision))
            .then(result => expect(result.status).to.eq('SAVED'));
        readSudoFile().then(file => {
            expect(file.values).not.to.have.property('rootLogin.allowedIps');
            expect(file.values['rule.deployers.target']).to.eq('sudo-e2e-deploy-account');
        });
        readSettings().then(settings => expect(settings.warnings).to.deep.eq([]));
    });
});
