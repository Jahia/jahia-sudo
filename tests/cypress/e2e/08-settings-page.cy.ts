import {configureSudo, resetSudo, sudoState} from './utils/sudo';
import {auditLines, readSettings, readSudoFile, SETTINGS_PAGE} from './utils/settings';
import {ADMINISTRATOR, now, waitForMail} from './utils/mailpit';

/** The first line that the default file must keep, or Jahia replaces the file at each start. */
const DEFAULT_MARKER = '# default configuration - won\u0027t be overridden';
const PAGE_CHANGE = 'SETTINGS_CHANGED via=page';
/** The interface of Jahia takes some time to load, more on a server that just started. */
const PATIENCE = {timeout: 30000};
const RULES: Record<string, string> = {
    enabled: 'true',
    rootLogin: 'allow',
    'elevation.durationSeconds': '900',
    'rule.readers.users': 'sudo-e2e-reader'
};

const sel = (role: string): string => `[data-sel-role="${role}"]`;
const fieldOf = (name: string): Cypress.Chainable<JQuery<HTMLElement>> =>
    cy.get(`#jahia-sudo-settings-${name}`, PATIENCE);

const openThePage = (): void => {
    cy.intercept('POST', '**/modules/graphql', request => {
        const bodies = Array.isArray(request.body) ? request.body : [request.body];
        if (bodies.some((body: {operationName?: string}) => body.operationName === 'JahiaSudoSettings')) {
            request.alias = 'settings';
        } else if (bodies.some((body: {operationName?: string}) => body.operationName === 'JahiaSudoSaveSettings')) {
            request.alias = 'save';
        }
    });
    cy.visit(SETTINGS_PAGE);
    cy.wait('@settings', PATIENCE);
    cy.get(sel('jahia-sudo-settings'), PATIENCE).should('be.visible');
};

describe('Sudo for Jahia - the page of the settings, as root', () => {
    beforeEach(() => {
        configureSudo(RULES).then(output => expect(output).to.contain('RULES=1'));
        cy.login();
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
    });

    it('shows the settings in use, and says that a save ends every elevation', () => {
        openThePage();

        // The layout of the server administration: the title and the save action in the header, and
        // the content that scrolls over the whole width of the content area, up to the right edge.
        cy.get('h1:visible').should('have.length', 1).and('contain', 'Sudo settings');
        cy.get('header').contains('h1', 'Sudo settings').closest('header').find(sel('jahia-sudo-settings-save'));
        cy.get('form#jahia-sudo-settings-form').then(form => {
            let scroller = form[0].parentElement;

            while (scroller && !['auto', 'scroll'].includes(getComputedStyle(scroller).overflowY)) {
                scroller = scroller.parentElement;
            }

            expect(scroller, 'the scrolling content').not.to.eq(null);
            cy.window().then(win => {
                const right = scroller.getBoundingClientRect().right;
                expect(win.innerWidth - right, 'room right of the scrolling content').to.be.lessThan(1);
            });
        });
        fieldOf('durationSeconds').should('have.value', '900');
        cy.get(sel('jahia-sudo-settings-rule')).should('have.length', 1);
        cy.get(sel('jahia-sudo-settings-save')).should('be.disabled');
        cy.get(sel('jahia-sudo-settings-save')).then(button => {
            const notice = Cypress.$(`#${button.attr('aria-describedby')}`);
            expect(notice.text(), 'notice of the save button').to.contain('Saving ends every elevation');
        });
        cy.get(sel('jahia-sudo-settings-mail-status')).should('have.attr', 'data-status', 'READY');
    });

    it('saves a change into the file of karaf/etc, applies it, mails it and audits it', () => {
        auditLines(PAGE_CHANGE).then(before => cy.wrap(before.count).as('auditCount'));
        readSudoFile().then(file => cy.wrap(file.comments).as('commentCount'));
        now().as('since');
        openThePage();
        fieldOf('durationSeconds').clear();
        fieldOf('durationSeconds').type('123');
        cy.get(sel('jahia-sudo-settings-save')).should('be.enabled').click();
        cy.wait('@save', PATIENCE);

        cy.get(sel('jahia-sudo-settings-message'), PATIENCE)
            .should('have.attr', 'data-type', 'saved')
            .and('contain', 'Every elevation has ended');
        fieldOf('durationSeconds').should('have.value', '123');

        sudoState().then(state => expect(state, 'duration that the module uses').to.contain('DURATION=123'));
        readSettings().then(settings => expect(settings.durationSeconds).to.eq(123));
        cy.get<number>('@commentCount').then(commentsBefore =>
            readSudoFile().then(file => {
                expect(file.exists, 'file in karaf/etc').to.eq(true);
                expect(file.firstLine, 'first line of the file').to.eq(DEFAULT_MARKER);
                expect(file.values['elevation.durationSeconds'], 'value in the file').to.eq('123');
                expect(file.values['rule.readers.users'], 'rule in the file').to.eq('sudo-e2e-reader');
                // Earlier specs replace the whole configuration and drop comments; the save keeps the rest.
                expect(file.comments, 'comments of the file after the save').to.eq(commentsBefore);
            })
        );

        cy.get<number>('@since')
            .then(since =>
                waitForMail(since, [
                    '- elevation.durationSeconds: 900 -> 123',
                    'Origin: page of the administration, saved by root'
                ])
            )
            .then(mail => {
                expect(mail.to, 'recipient of the mail').to.deep.eq([ADMINISTRATOR]);
                expect(mail.text).to.contain('Server: ');
                expect(mail.text).to.contain('This change ended every elevation.');
            });

        cy.get<number>('@auditCount').then(countBefore =>
            auditLines(PAGE_CHANGE).then(after => {
                const last = after.lines[after.lines.length - 1];
                expect(after.count, 'audit lines of a change from the page').to.be.greaterThan(countBefore);
                expect(last).to.contain('user=root');
                expect(last).to.contain('keys=[elevation.durationSeconds]');
            })
        );
    });

    it('saves with the Enter key in a field, through the save button of the header', () => {
        openThePage();
        fieldOf('durationSeconds').clear();
        fieldOf('durationSeconds').type('456{enter}');
        cy.wait('@save', PATIENCE);

        cy.get(sel('jahia-sudo-settings-message'), PATIENCE).should('have.attr', 'data-type', 'saved');
        readSettings().then(settings => expect(settings.durationSeconds).to.eq(456));
    });

    it('adds and removes a rule, moves the focus to the right field each time, and saves it', () => {
        openThePage();
        // Cypress does not press a button with the Enter key; the unit tests of the page do.
        cy.get(sel('jahia-sudo-settings-rule-add')).click();
        cy.focused().should('have.attr', 'aria-required', 'true').type('deployers');
        cy.get(sel('jahia-sudo-settings-rule'))
            .eq(1)
            .within(() => {
                cy.get('input').eq(1).type('sudo-e2e-deployer');
                // A new rule starts with root, written in its field: the user replaces it.
                cy.get('input').eq(3).should('have.value', 'root').clear();
                cy.get('input').eq(3).type('sudo-e2e-deploy-account');
            });
        cy.get(sel('jahia-sudo-settings-save')).click();
        cy.get(sel('jahia-sudo-settings-message'), PATIENCE).should('have.attr', 'data-type', 'saved');
        readSudoFile().then(file => {
            expect(file.values['rule.deployers.users']).to.eq('sudo-e2e-deployer');
            expect(file.values['rule.deployers.target']).to.eq('sudo-e2e-deploy-account');
        });

        // The server gives the rules by identifier: deployers comes first now.
        cy.contains(sel('jahia-sudo-settings-rule'), 'Rule 1: deployers')
            .find(sel('jahia-sudo-settings-rule-remove'))
            .click();
        // The focus goes to the rule that takes the place of the removed one.
        cy.focused().should('have.value', 'readers');
        cy.get(sel('jahia-sudo-settings-save')).click();
        cy.get(sel('jahia-sudo-settings-message'), PATIENCE).should('have.attr', 'data-type', 'saved');
        readSudoFile().then(file => {
            expect(file.values, 'keys of the removed rule').not.to.have.property('rule.deployers.users');
            expect(file.values['rule.readers.users']).to.eq('sudo-e2e-reader');
        });
    });
});
