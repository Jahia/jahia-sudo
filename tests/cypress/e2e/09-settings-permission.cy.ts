import {createUser, deleteUser, grantRoles} from '@jahia/cypress';
import {configureSudo, resetSudo, USER_PASSWORD, withRootHelpers} from './utils/sudo';
import {
    auditLines,
    expectRefused,
    postSettings,
    querySettings,
    readSettings,
    readSudoFile,
    saveSettings,
    serverRole,
    SETTINGS_PERMISSION,
    toInput
} from './utils/settings';

/** A server administrator: the role server-administrator on the root node, and nothing more. */
const SERVER_ADMIN = 'sudo-e2e-server-admin';
/** A user whose role holds the permission of the page, and the access to the administration. */
const EDITOR = 'sudo-e2e-settings-editor';
/** A user with no role. */
const PLAIN = 'sudo-e2e-plain';
const USERS = [SERVER_ADMIN, EDITOR, PLAIN];
const EDITOR_ROLE = 'sudo-e2e-settings-editor';
const ADMINISTRATION = '/jahia/administration';
const PATIENCE = {timeout: 30000};
const RULES: Record<string, string> = {enabled: 'true', rootLogin: 'allow', 'rule.readers.users': 'sudo-e2e-reader'};

/** The entry of the page in the navigation of the server administration. */
const sudoEntry = (): string => '[role="treeitem"]';

const expectEveryRefusal = (who: string): void => {
    querySettings().then(response => expectRefused(response, `the read of ${who}`));
    postSettings(
        {
            enabled: false,
            durationSeconds: 60,
            maxAttempts: 3,
            attemptWindowSeconds: 600,
            factorMinAgeSeconds: 0,
            rules: [],
            rootLogin: 'allow',
            allowedIps: [],
            clientIpHeader: '',
            clientIpPosition: '',
            trustContainerAddress: false,
            notifyOnConfigChange: true
        },
        'any-revision',
        {confirmNoRule: true}
    ).then(response => expectRefused(response, `the save of ${who}`));
    readSudoFile().then(file => expect(file.values.enabled, 'enabled in the file').to.eq('true'));
};

describe('Sudo for Jahia - the permission of the page of the settings', () => {
    before(() => {
        resetSudo();
        serverRole('create', EDITOR_ROLE, [SETTINGS_PERMISSION, 'administrationAccess']).then(output =>
            expect(output).to.contain(`/${SETTINGS_PERMISSION}`)
        );
        withRootHelpers(() => {
            USERS.forEach(user => {
                deleteUser(user);
                createUser(user, USER_PASSWORD);
            });
            grantRoles('/', ['server-administrator'], SERVER_ADMIN, 'USER');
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
        withRootHelpers(() => USERS.forEach(user => deleteUser(user)));
        serverRole('remove', EDITOR_ROLE);
    });

    it('shows the entry of the page to root, in the server administration', () => {
        cy.login();
        cy.visit(ADMINISTRATION);
        cy.contains(sudoEntry(), /^Sudo$/, PATIENCE).should('be.visible');
    });

    it('refuses the page to a server administrator who lacks the permission, and audits the refusal', () => {
        auditLines(`SETTINGS_SAVE_REFUSED reason=FORBIDDEN user=${SERVER_ADMIN}`).then(before => {
            cy.login(SERVER_ADMIN, USER_PASSWORD);
            cy.visit(ADMINISTRATION);
            // The administration is open to this user: wait for its navigation before the check.
            cy.get(sudoEntry(), PATIENCE).should('have.length.greaterThan', 1);
            cy.contains(sudoEntry(), /^Sudo$/).should('not.exist');

            expectEveryRefusal('a server administrator');
            auditLines(`SETTINGS_SAVE_REFUSED reason=FORBIDDEN user=${SERVER_ADMIN}`).then(after =>
                expect(after.count, 'audit lines of the refusal').to.be.greaterThan(before.count)
            );
            auditLines(`SETTINGS_READ_REFUSED reason=FORBIDDEN user=${SERVER_ADMIN}`).then(after =>
                expect(after.count, 'audit lines of the refused read').to.be.greaterThan(0)
            );
        });
    });

    it('lets a user whose role holds the permission see the entry, read the settings and save them', () => {
        cy.login(EDITOR, USER_PASSWORD);
        cy.visit(ADMINISTRATION);
        cy.contains(sudoEntry(), /^Sudo$/, PATIENCE).should('be.visible');

        readSettings().then(settings => {
            expect(settings.rules.map(rule => rule.id)).to.deep.eq(['readers']);
            saveSettings({...toInput(settings), maxAttempts: 5}, settings.revision).then(result => {
                expect(result.status, 'status of the save of the editor').to.eq('SAVED');
            });
        });
        readSudoFile().then(file => expect(file.values['elevation.maxAttempts']).to.eq('5'));
        auditLines(`SETTINGS_CHANGED via=page user=${EDITOR}`).then(lines =>
            expect(lines.count, 'audit lines of the save of the editor').to.be.greaterThan(0)
        );
    });

    it('refuses the settings to a visitor', () => {
        expectEveryRefusal('a visitor');
    });

    it('refuses the settings to a user with no role', () => {
        cy.login(PLAIN, USER_PASSWORD);
        expectEveryRefusal('a user with no role');
    });
});
