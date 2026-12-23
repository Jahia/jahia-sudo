import {configureSudo, resetSudo} from './utils/sudo';
import {auditLines, editSudoFile, readSettings, saveSettings, toInput} from './utils/settings';
import {ADMINISTRATOR, expectNoMail, now, waitForMail} from './utils/mailpit';

const RULES: Record<string, string> = {
    enabled: 'true',
    rootLogin: 'allow',
    'elevation.maxAttempts': '3',
    'notification.configChange': 'true',
    'rule.readers.users': 'sudo-e2e-reader'
};

describe('Sudo for Jahia - the mail about a change of the settings', () => {
    beforeEach(() => {
        cy.clearCookies();
        configureSudo(RULES).then(output => expect(output).to.contain('RULES=1'));
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
    });

    it('tells the administrator about a change of the file, with no known author', () => {
        now().then(since => {
            editSudoFile('elevation.maxAttempts', '6');

            waitForMail(since, ['- elevation.maxAttempts: 3 -> 6', 'Origin: file, author unknown']).then(mail => {
                expect(mail.to).to.deep.eq([ADMINISTRATOR]);
                expect(mail.text).not.to.contain('saved by');
            });
            auditLines('SETTINGS_CHANGED via=file user=- keys=[elevation.maxAttempts]').then(lines =>
                expect(lines.count, 'audit lines of the change of the file').to.be.greaterThan(0)
            );
        });
    });

    it('names each entry that a list gained or lost', () => {
        now().then(since => {
            editSudoFile('rule.readers.users', 'sudo-e2e-other, sudo-e2e-newcomer');

            waitForMail(since, [
                '- rule.readers.users: sudo-e2e-reader -> sudo-e2e-other, sudo-e2e-newcomer',
                '  added: sudo-e2e-other, sudo-e2e-newcomer',
                '  removed: sudo-e2e-reader'
            ]);
        });
    });

    it('sends one last mail when the notifications are turned off, then none', () => {
        cy.login();
        now().as('since');
        readSettings()
            .then(settings => saveSettings({...toInput(settings), notifyOnConfigChange: false}, settings.revision))
            .then(result => expect(result.status).to.eq('SAVED'));
        cy.get<number>('@since').then(since =>
            waitForMail(since, [
                '- notification.configChange: true -> false',
                'this is the last mail about a change',
                'saved by root'
            ])
        );

        readSettings()
            .then(settings => {
                expect(settings.notifyOnConfigChange).to.eq(false);
                return saveSettings({...toInput(settings), maxAttempts: 7}, settings.revision);
            })
            .then(result => expect(result.status).to.eq('SAVED'));
        cy.get<number>('@since').then(since => expectNoMail(since, ['- elevation.maxAttempts: 3 -> 7']));
    });
});
