import {addUserToGroup, createUser, deleteUser} from '@jahia/cypress';
import {
    configureSudo,
    expectIdentity,
    graphql,
    resetSudo,
    sudoStatus,
    USER_PASSWORD,
    withRootHelpers
} from './utils/sudo';

/** A user of the group privileged, which may open the interface of Jahia, and whom a rule names. */
const NAVIGATOR = 'sudo-e2e-navigator';
/** A user of the group privileged whom no rule names. */
const BYSTANDER = 'sudo-e2e-bystander';
/** A user that is neither root nor privileged, and whom no rule names. */
const PASSER_BY = 'sudo-e2e-passer-by';
const QUERY_TARGETS = 'query { sudo { targets { name durationSeconds proofs { type available } } } }';

/** What the field of the targets answers for the session of the browser. */
const sudoTargets = (): Cypress.Chainable<unknown[]> =>
    graphql(QUERY_TARGETS).then(response => {
        expect(response.status, 'HTTP status of the targets query').to.eq(200);
        expect(response.body.errors, 'errors of the targets query').to.eq(undefined);
        return response.body.data.sudo.targets;
    });
const PRIVILEGED = 'privileged';
const WRONG_PROOF = 'not-my-password';
const DASHBOARD = '/jahia/dashboard';
/** The interface of Jahia takes some time to load, more on a server that just started. */
const PATIENCE = {timeout: 30000};

const RULES: Record<string, string> = {
    enabled: 'true',
    'rule.navigators.users': NAVIGATOR
};

const sel = (role: string): string => `[data-sel-role="${role}"]`;
/** Where each element is on the page. */
const boxesOf = (elements: JQuery<HTMLElement>): DOMRect[] =>
    Array.from(elements).map(element => element.getBoundingClientRect());
const entry = (): Cypress.Chainable<JQuery<HTMLElement>> => cy.get(sel('jahia-sudo-nav-item'), PATIENCE);

/** The GraphQL requests of the browser, one by one or in a batch. */
const operationsOf = (
    body: unknown
): Array<{operationName?: string; query?: string; variables?: Record<string, unknown>}> =>
    (Array.isArray(body) ? body : [body]) as Array<{operationName?: string}>;

/** Names the requests of the module, so that a test can wait for them and read them. */
const watchTheRequestsOfTheModule = (): void => {
    cy.intercept('POST', '**/modules/graphql', request => {
        const names = operationsOf(request.body).map(operation => operation.operationName);
        if (names.includes('JahiaSudoState')) {
            request.alias = 'sudoState';
        } else if (names.includes('JahiaSudoElevate')) {
            request.alias = 'elevate';
        }
    });
};

const openTheInterface = (): void => {
    watchTheRequestsOfTheModule();
    cy.visit(DASHBOARD);
    cy.wait('@sudoState', PATIENCE);
};

const OLD_PAGE_MARK = 'sudoE2eOldPage';
/** The switch of @jahia/cypress that turns off its logger of JavaScript errors. */
const JS_LOGGER_OFF = 'JAHIA_HOOKS_DISABLE_JS_LOGGER';
const marksOf = (win: Window): Record<string, unknown> => win as unknown as Record<string, unknown>;

/**
 * Clicks a button that reloads the page, then waits until the new page has loaded. The logger of
 * JavaScript errors of @jahia/cypress queues its own commands on each load of a page, which can
 * change the subject of a chain that runs at that moment. It is off during the reload only:
 * Cypress still fails the test on an uncaught error of the new page.
 */
const clickAndWaitForTheReload = (role: string): void => {
    cy.window().then(win => {
        marksOf(win)[OLD_PAGE_MARK] = true;
        Cypress.env(JS_LOGGER_OFF, true);
    });
    cy.get(sel(role)).click();
    cy.window(PATIENCE).should(win => {
        expect(marksOf(win)[OLD_PAGE_MARK], 'a new page').to.eq(undefined);
        expect(win.document.readyState, 'state of the new page').to.eq('complete');
    });
    cy.then(() => Cypress.env(JS_LOGGER_OFF, false));
};

/**
 * The entry Administration of jahia-administration shows when GraphQL grants administrationAccess
 * on the root node, or siteAdministrationAccess on the current site: root has it, the users of
 * these specs do not. GraphQL follows the elevation, so the entry follows it too.
 */
const ADMINISTRATION_ENTRY = '[role="administration-menu-item"]';

describe('Sudo for Jahia - the entry of the navigation bar', () => {
    before(() => {
        resetSudo();
        withRootHelpers(() => {
            [NAVIGATOR, BYSTANDER, PASSER_BY].forEach(user => {
                deleteUser(user);
                createUser(user, USER_PASSWORD);
            });
            [NAVIGATOR, BYSTANDER].forEach(user => addUserToGroup(user, PRIVILEGED));
        });
    });

    beforeEach(() => {
        configureSudo(RULES).then(output => expect(output).to.contain('RULES=1'));
    });

    afterEach(() => {
        Cypress.env(JS_LOGGER_OFF, false);
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        withRootHelpers(() => [NAVIGATOR, BYSTANDER, PASSER_BY].forEach(user => deleteUser(user)));
    });

    it('lets a user that a rule names start an elevation, see it, and end it', () => {
        cy.login(NAVIGATOR, USER_PASSWORD);
        openTheInterface();
        entry()
            .should('have.attr', 'data-sel-state', 'not-elevated')
            .and('have.attr', 'role', 'button')
            .and('have.attr', 'aria-label', 'Elevation: not active. Open to start an elevation.')
            .click();

        cy.get(sel('jahia-sudo-elevate-dialog'))
            .should('be.visible')
            .and('contain', 'You will act as root for 15 minutes.')
            .and('contain', 'the page reloads');
        cy.get(sel('jahia-sudo-proof'))
            .should('have.attr', 'type', 'password')
            .and('have.attr', 'autocomplete', 'current-password')
            .type(USER_PASSWORD, {log: false});
        clickAndWaitForTheReload('jahia-sudo-elevate-submit');

        // The proof travels as a variable, never in the text of the query.
        cy.wait('@elevate').then(interception => {
            const operation = operationsOf(interception.request.body)[0];
            expect(operation.variables.value, 'proof in the variables').to.eq(USER_PASSWORD);
            expect(operation.query, 'text of the query').not.to.contain(USER_PASSWORD);
        });
        // The page reloads: the whole interface is the one of root.
        entry().should('have.attr', 'data-sel-state', 'elevated').and('contain', 'Acting as root');
        entry()
            .invoke('attr', 'aria-label')
            .should('match', /^Acting as root, 1[45] min left\. Elevation active/);
        cy.get(ADMINISTRATION_ENTRY, PATIENCE).should('be.visible');
        expectIdentity('root');

        entry().click();
        cy.get(sel('jahia-sudo-elevated-dialog'))
            .should('be.visible')
            .and('contain', `You signed in as ${NAVIGATOR}. You act as root.`)
            .and('contain', 'Time left:');
        clickAndWaitForTheReload('jahia-sudo-drop');

        entry().should('have.attr', 'data-sel-state', 'not-elevated');
        cy.get('[role="profile-menu-item"]', PATIENCE).should('be.visible');
        cy.get(ADMINISTRATION_ENTRY).should('not.exist');
        expectIdentity(NAVIGATOR);
        sudoStatus().then(status => expect(status.elevated, 'elevated after the end').to.eq(false));
    });

    it('keeps the dialog open after a wrong proof, says why, and empties the field', () => {
        cy.login(NAVIGATOR, USER_PASSWORD);
        openTheInterface();
        entry().click();

        cy.get(sel('jahia-sudo-proof')).type(WRONG_PROOF);
        cy.get(sel('jahia-sudo-elevate-submit')).click();

        cy.get(sel('jahia-sudo-error'))
            .should('have.attr', 'role', 'alert')
            .and('contain', 'The proof is not correct. Try again.');
        cy.get(sel('jahia-sudo-proof'))
            .should('have.value', '')
            .and('have.attr', 'aria-invalid', 'true')
            .and('have.focus');
        cy.get(sel('jahia-sudo-elevate-dialog')).should('be.visible');
        cy.location('href').should('not.contain', WRONG_PROOF);
        cy.window().then(win => {
            expect(JSON.stringify({...win.localStorage}), 'local storage').not.to.contain(WRONG_PROOF);
            expect(JSON.stringify({...win.sessionStorage}), 'session storage').not.to.contain(WRONG_PROOF);
        });
        sudoStatus().then(status => expect(status.elevated, 'elevated after a wrong proof').to.eq(false));

        // Escape closes the dialog and gives the focus back to the entry.
        cy.focused().type('{esc}');
        cy.get(sel('jahia-sudo-elevate-dialog')).should('not.exist');
        cy.focused().should('have.attr', 'data-sel-role', 'jahia-sudo-nav-item');
    });

    it('reads as one dialog: the label has the size of the text around it, with room between the parts', () => {
        cy.login(NAVIGATOR, USER_PASSWORD);
        openTheInterface();
        entry().click();

        cy.get(sel('jahia-sudo-elevate-dialog'))
            .should('be.visible')
            .within(() => {
                cy.get('form > p').should('have.length', 2);
                cy.get('form > p')
                    .first()
                    .then(intro => {
                        const size = intro.css('font-size');
                        cy.get('form label').should('have.css', 'font-size', size);
                        cy.get(sel('jahia-sudo-proof')).should('have.css', 'font-size', size);
                        cy.get('form p').last().should('have.css', 'font-size', size);
                    });
                cy.get('form > p, form label').then(parts => {
                    const [intro, reload, label] = boxesOf(parts);
                    expect(reload.top - intro.bottom, 'room between the two paragraphs').to.be.greaterThan(0);
                    expect(label.top - reload.bottom, 'room between the paragraph and the label').to.be.greaterThan(0);
                });
                // A target of 44 pixels high for the field of the proof.
                cy.get(sel('jahia-sudo-proof')).invoke('outerHeight').should('be.at.least', 44);
            });
    });

    it('shows no entry to a privileged user that no rule names', () => {
        cy.login(BYSTANDER, USER_PASSWORD);
        openTheInterface();

        // The rest of the navigation bar is there, and the module answered: it shows nothing.
        cy.get('[role="profile-menu-item"]', PATIENCE).should('be.visible');
        cy.get(sel('jahia-sudo-nav-item')).should('not.exist');
        sudoStatus().then(status => expect(status.elevated, 'elevated').to.eq(false));
    });

    it('tells each user only about the rules that name this user', () => {
        cy.login(NAVIGATOR, USER_PASSWORD);
        sudoTargets().should('deep.equal', [
            {name: 'root', durationSeconds: 900, proofs: [{type: 'password', available: true}]}
        ]);

        cy.clearCookies();
        cy.login(PASSER_BY, USER_PASSWORD);
        sudoTargets().should('deep.equal', []);

        cy.clearCookies();
        sudoTargets().should('deep.equal', []);
    });

    it('shows no entry when the module is switched off', () => {
        configureSudo({...RULES, enabled: 'false'});
        cy.login(NAVIGATOR, USER_PASSWORD);
        openTheInterface();

        cy.get('[role="profile-menu-item"]', PATIENCE).should('be.visible');
        cy.get(sel('jahia-sudo-nav-item')).should('not.exist');
    });
});
