import {configureSudo, resetSudo} from './utils/sudo';
import {editSudoFile, readSettings, readSudoFile, saveSettings, SETTINGS_PAGE, toInput} from './utils/settings';

const PATIENCE = {timeout: 30000};
const RULES: Record<string, string> = {
    enabled: 'true',
    rootLogin: 'allow',
    'elevation.maxAttempts': '3',
    'rule.readers.users': 'sudo-e2e-reader'
};

const sel = (role: string): string => `[data-sel-role="${role}"]`;

describe('Sudo for Jahia - a change of the settings made meanwhile', () => {
    beforeEach(() => {
        cy.clearCookies();
        configureSudo(RULES).then(output => expect(output).to.contain('RULES=1'));
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
    });

    it('refuses the save of the page, keeps the other change, and offers to load the settings again', () => {
        cy.login();
        cy.visit(SETTINGS_PAGE);
        cy.get('#jahia-sudo-settings-durationSeconds', PATIENCE).clear();
        cy.get('#jahia-sudo-settings-durationSeconds').type('300');
        editSudoFile('elevation.maxAttempts', '4');

        cy.get(sel('jahia-sudo-settings-save')).click();
        cy.get(sel('jahia-sudo-settings-message'), PATIENCE)
            .should('have.attr', 'data-type', 'conflict')
            .and('have.attr', 'role', 'alert')
            .and('contain', 'someone changed the settings');
        readSudoFile().then(file => {
            expect(file.values['elevation.maxAttempts'], 'the change of the file stays').to.eq('4');
            expect(file.values, 'the change of the page is not saved').not.to.have.property(
                'elevation.durationSeconds',
                '300'
            );
        });

        cy.get(sel('jahia-sudo-settings-reload')).click();
        cy.get('#jahia-sudo-settings-maxAttempts').should('have.value', '4');
        cy.get('#jahia-sudo-settings-durationSeconds').should('not.have.value', '300');
        cy.get(sel('jahia-sudo-settings-message')).should('have.attr', 'data-type', 'reloaded');
    });

    it('refuses a save through the API that carries an old revision', () => {
        cy.login();
        readSettings().then(settings => {
            configureSudo({...RULES, 'elevation.maxAttempts': '6'});
            saveSettings({...toInput(settings), durationSeconds: 120}, settings.revision).then(result => {
                expect(result.status).to.eq('CONFLICT');
                expect(result.success).to.eq(false);
                expect(result.revision, 'the revision of the settings now').not.to.eq(settings.revision);
            });
        });
        readSudoFile().then(file => expect(file.values['elevation.maxAttempts']).to.eq('6'));
    });
});
