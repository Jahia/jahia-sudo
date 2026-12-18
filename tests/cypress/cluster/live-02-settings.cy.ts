import {now} from '../e2e/utils/mailpit';
import {
    BROWSING,
    configureCluster,
    expectAuditOn,
    fileOn,
    groovyOn,
    newSession,
    PROCESSING,
    saveOn,
    signIn,
    waitForSettingsOn
} from './utils/cluster';
import {createAccounts, EDITOR, PASSWORD, RULES} from './utils/accounts';
import {expectOneMail} from './utils/mails';

describe('Sudo in a cluster - one change of the settings, one mail', () => {
    before(() => {
        createAccounts();
    });

    beforeEach(() => {
        configureCluster(RULES);
    });

    it('applies a save of the page on the browsing node to both nodes, and mails it once with its author', () => {
        const session = newSession();
        // A value that no other spec uses, so that its mail cannot be another one.
        const minutes = 11 + (Date.now() % 50);
        const seconds = String(minutes * 60);
        signIn(BROWSING, session, {user: EDITOR, pass: PASSWORD});

        now().then(since => {
            saveOn(BROWSING, session, {attemptWindowSeconds: minutes * 60});

            waitForSettingsOn(BROWSING, settings => settings.attemptWindowSeconds === minutes * 60, 'the save');
            waitForSettingsOn(PROCESSING, settings => settings.attemptWindowSeconds === minutes * 60, 'the save');
            fileOn(BROWSING).then(values => expect(values['elevation.attemptWindowSeconds']).to.eq(seconds));
            fileOn(PROCESSING).then(values => expect(values['elevation.attemptWindowSeconds']).to.eq(seconds));

            expectOneMail(since, [
                '- elevation.attemptWindowSeconds: ',
                ` -> ${seconds}`,
                `Origin: page of the administration on the cluster node ${BROWSING.id}, saved by ${EDITOR}`
            ]);
            expectAuditOn(BROWSING, `SETTINGS_CHANGED via=page user=${EDITOR} keys=[elevation.attemptWindowSeconds]`);
            expectAuditOn(
                PROCESSING,
                `SETTINGS_CHANGED via=cluster user=${EDITOR} node=${BROWSING.id} keys=[elevation.attemptWindowSeconds]`
            );
        });
    });

    it('replicates an edit of the file and mails it once, with no known author', () => {
        const value = String(100 + (Date.now() % 800));

        now().then(since => {
            groovyOn(PROCESSING, 'groovy/editSudoFile.groovy', {
                KEY_NAME: 'proof.factorMinAgeSeconds',
                KEY_VALUE: value
            }).then(output => expect(output).to.contain('EDITED=true'));

            waitForSettingsOn(
                BROWSING,
                settings => String(settings.factorMinAgeSeconds) === value,
                'the edit of the file'
            );
            fileOn(BROWSING).then(values => expect(values['proof.factorMinAgeSeconds']).to.eq(value));

            expectOneMail(since, [
                ` -> ${value}`,
                'Origin: file of this node or of another node of the cluster, author unknown'
            ]).then(text => expect(text).not.to.contain('saved by'));
            expectAuditOn(PROCESSING, 'SETTINGS_CHANGED via=file user=- keys=[proof.factorMinAgeSeconds]');
            expectAuditOn(BROWSING, 'SETTINGS_CHANGED via=file user=- keys=[proof.factorMinAgeSeconds]');
        });
    });
});
