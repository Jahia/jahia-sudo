import {expectNoMail, now} from '../e2e/utils/mailpit';
import {BROWSING, expectAuditOn, newSession, saveOn, signIn, waitForSettingsOn} from './utils/cluster';
import {EDITOR, PASSWORD} from './utils/accounts';
import {SAVED_WHILE_DOWN} from './utils/markers';

// The script ci.startup.cluster.sh stops the processing node before this phase: only the browsing node answers.
// The editor exists since the earlier phases; down-after checks the mail of the processing node.
describe('Sudo in a cluster - a change while the processing node is stopped', () => {
    it('saves on the browsing node, which audits the change and sends no mail', () => {
        const session = newSession();
        signIn(BROWSING, session, {user: EDITOR, pass: PASSWORD}, null);

        now().then(since => {
            saveOn(BROWSING, session, SAVED_WHILE_DOWN);

            waitForSettingsOn(
                BROWSING,
                settings => settings.durationSeconds === SAVED_WHILE_DOWN.durationSeconds,
                'the saved value'
            );
            expectAuditOn(BROWSING, `SETTINGS_CHANGED via=page user=${EDITOR} keys=[elevation.durationSeconds]`);
            expectNoMail(since, [` -> ${SAVED_WHILE_DOWN.durationSeconds}`]);
        });
    });
});
