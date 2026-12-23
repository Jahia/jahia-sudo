import {createUser, deleteUser, grantRoles} from '@jahia/cypress';
import {configureSudo, resetSudo, runGroovy, USER_PASSWORD, withRootHelpers} from './utils/sudo';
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
/**
 * A member of the server group administrators, with no role: Jahia grants such a member every
 * permission before it looks at the roles, so this user holds the permission of the page, as root.
 */
const ADMIN_MEMBER = 'sudo-e2e-admin-member';
const ADMINISTRATORS = 'administrators';
/** A user whose role holds the permission of the page, and the access to the administration. */
const EDITOR = 'sudo-e2e-settings-editor';
/** A user with no role. */
const PLAIN = 'sudo-e2e-plain';
const USERS = [SERVER_ADMIN, EDITOR, PLAIN, ADMIN_MEMBER];
const EDITOR_ROLE = 'sudo-e2e-settings-editor';
const ADMINISTRATION = '/jahia/administration';
const PATIENCE = {timeout: 30000};
const RULES: Record<string, string> = {enabled: 'true', rootLogin: 'allow', 'rule.readers.users': 'sudo-e2e-reader'};

/** Adds the user to a global group, or removes it, and checks the membership that results. */
const membership = (action: 'add' | 'remove', user: string, group: string): void => {
    runGroovy('groovy/groupMembership.groovy', {MEMBER_ACTION: action, MEMBER_USER: user, MEMBER_GROUP: group}).then(
        output => {
            expect(output, `result of the ${action} of ${user} in ${group}`).to.contain(`DONE=${action}`);
            expect(output, `membership of ${user} in ${group}`).to.contain(`MEMBER=${action === 'add'}`);
        }
    );
};

/** The entries of the navigation of the server administration. */
const sudoEntry = (): string => '[role="treeitem"]';
/** The group "Users and Roles" of the server administration, which holds the entry of the page. */
const USERS_AND_ROLES = 'li[role="treeitem"][data-sel-role="usersAndRoles"]';
/** Where the module registers its entry: after the last entry of Jahia in the group, at 70. */
const SUDO_TARGET = 'administration-server-usersAndRoles:80';

/** Opens the group "Users and Roles": the tree opens a group only on the path to the selected page. */
const openUsersAndRoles = (): void => {
    cy.get(USERS_AND_ROLES, PATIENCE)
        .should('be.visible')
        .then(group => {
            if (group.attr('aria-expanded') !== 'true') {
                cy.wrap(group).children().first().click();
            }
        });
    cy.get(USERS_AND_ROLES).should('have.attr', 'aria-expanded', 'true');
};

/**
 * The texts of the entries of the opened group "Users and Roles". The tree is a flat list: the entries
 * of a group follow it, one level deeper, until the next entry of the level of the group.
 */
const textsOfTheGroup = (): Cypress.Chainable<string[]> =>
    cy.get(sudoEntry()).then(items => {
        const all = Array.from(items);
        const start = all.findIndex(item => item.matches(USERS_AND_ROLES));
        const level = Number(all[start].getAttribute('aria-level'));
        const after = all.slice(start + 1);
        const end = after.findIndex(item => Number(item.getAttribute('aria-level')) <= level);
        const entries = end < 0 ? after : after.slice(0, end);
        return entries.map(entry => (entry.textContent || '').trim());
    });

/** Checks that the entry "Sudo" is the last entry of the opened group "Users and Roles", and returns it. */
const sudoEntryInTheGroup = (): Cypress.Chainable<JQuery<HTMLElement>> => {
    textsOfTheGroup().should(texts => expect(texts[texts.length - 1], 'last entry of the group').to.eq('Sudo'));
    return cy
        .get(`[data-sel-role="jahia-sudo-settings"]${sudoEntry()}`)
        .should('have.length', 1)
        .and('be.visible')
        .and('have.attr', 'data-registry-target', SUDO_TARGET);
};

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
        membership('add', ADMIN_MEMBER, ADMINISTRATORS);
    });

    beforeEach(() => {
        cy.clearCookies();
        configureSudo(RULES).then(output => expect(output).to.contain('RULES=1'));
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        membership('remove', ADMIN_MEMBER, ADMINISTRATORS);
        withRootHelpers(() => USERS.forEach(user => deleteUser(user)));
        serverRole('remove', EDITOR_ROLE);
    });

    it('shows the entry of the page to root, in the group Users and Roles of the server administration', () => {
        cy.login();
        cy.visit(ADMINISTRATION);
        openUsersAndRoles();
        // After the entries of Jahia in the group, the last of which are the properties of root.
        textsOfTheGroup().should('include', 'Users').and('include', 'Root user properties');
        sudoEntryInTheGroup();
    });

    it('refuses the page to a server administrator who lacks the permission, and audits the refusal', () => {
        auditLines(`SETTINGS_SAVE_REFUSED reason=FORBIDDEN user=${SERVER_ADMIN}`).then(before => {
            cy.login(SERVER_ADMIN, USER_PASSWORD);
            cy.visit(ADMINISTRATION);
            // The administration is open to this user: open the group of the page and see its other
            // entries before the check, so that the check looks where the entry would be.
            openUsersAndRoles();
            textsOfTheGroup().should(texts => {
                expect(texts, 'entries of the group').to.include('Users');
                expect(texts.length, 'number of entries of the group').to.be.greaterThan(2);
                expect(texts, 'entries of the group').not.to.include('Sudo');
            });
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
        // The group has no permission of its own: it shows to this user, with the page in it.
        openUsersAndRoles();
        sudoEntryInTheGroup().click();
        cy.location('pathname').should('eq', '/jahia/administration/jahia-sudo-settings');
        cy.contains('h1', 'Sudo settings', PATIENCE).should('be.visible');
        cy.get('#jahia-sudo-settings-durationSeconds', PATIENCE).should('be.visible');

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

    it('lets a member of the group administrators, with no role, read the settings and save them', () => {
        // Jahia opens its administration only to a member of the group privileged, which this user is
        // not: the settings API answers all the same, since the permission of the module is held.
        cy.login(ADMIN_MEMBER, USER_PASSWORD);
        readSettings().then(settings => {
            expect(settings.rules.map(rule => rule.id)).to.deep.eq(['readers']);
            saveSettings({...toInput(settings), maxAttempts: 4}, settings.revision).then(result => {
                expect(result.status, 'status of the save of the member of administrators').to.eq('SAVED');
            });
        });
        readSudoFile().then(file => expect(file.values['elevation.maxAttempts']).to.eq('4'));
        auditLines(`SETTINGS_CHANGED via=page user=${ADMIN_MEMBER}`).then(lines =>
            expect(lines.count, 'audit lines of the save of the member of administrators').to.be.greaterThan(0)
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
