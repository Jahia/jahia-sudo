import {
    BROWSING,
    configureCluster,
    fileOn,
    newSession,
    PROCESSING,
    saveOn,
    signIn,
    waitForSettingsOn
} from './utils/cluster';
import {createAccounts, EDITOR, PASSWORD, RULES} from './utils/accounts';
import {KEPT_ACROSS_RESTARTS} from './utils/markers';

// The script ci.startup.cluster.sh restarts each node after this phase; restart-check reads the
// values again.
describe('Sudo in a cluster - a save before the restart of the nodes', () => {
    before(() => {
        createAccounts();
        configureCluster(RULES);
    });

    it('saves from the page of the browsing node values that both nodes read and write in their file', () => {
        const session = newSession();
        signIn(BROWSING, session, {user: EDITOR, pass: PASSWORD});

        saveOn(BROWSING, session, KEPT_ACROSS_RESTARTS);

        [BROWSING, PROCESSING].forEach(node => {
            waitForSettingsOn(
                node,
                settings =>
                    settings.durationSeconds === KEPT_ACROSS_RESTARTS.durationSeconds &&
                    settings.attemptWindowSeconds === KEPT_ACROSS_RESTARTS.attemptWindowSeconds,
                'the saved values'
            );
            fileOn(node).then(values => {
                expect(values['elevation.durationSeconds'], `file of the ${node.label}`).to.eq(
                    String(KEPT_ACROSS_RESTARTS.durationSeconds)
                );
                expect(values['elevation.attemptWindowSeconds'], `file of the ${node.label}`).to.eq(
                    String(KEPT_ACROSS_RESTARTS.attemptWindowSeconds)
                );
            });
        });
    });
});
