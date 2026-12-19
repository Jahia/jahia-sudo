import {
    BROWSING,
    configureCluster,
    elevateOn,
    eventuallyIdentityOn,
    expectAuditOn,
    expectIdentityOn,
    groovyOn,
    JahiaNode,
    karafOn,
    newSession,
    PROCESSING,
    Session,
    settingsOn,
    signIn
} from './utils/cluster';
import {createAccounts, OPERATOR, PASSWORD, RULES} from './utils/accounts';

/** A node tells its epoch every 30 seconds: a node that missed a message learns it within this time. */
const HEARTBEAT_PATIENCE_MS = 45000;

/** Cuts or restores the link of the module to the topic of the cluster on one node; the module ships no hook. */
const linkOn = (node: JahiaNode, action: string, listener = ''): Cypress.Chainable<string> =>
    groovyOn(node, 'groovy/clusterLink.groovy', {LINK_ACTION: action, LISTENER_ID: listener});

describe('Sudo in a cluster - a node that cannot hear the other nodes', () => {
    let session: Session;

    before(() => {
        createAccounts();
        linkOn(BROWSING, 'heal');
    });

    after(() => {
        linkOn(BROWSING, 'heal');
    });

    beforeEach(() => {
        configureCluster(RULES);
        session = newSession();
    });

    it('honours and grants no elevation while it cannot listen, and honours them again once it can', () => {
        signIn(PROCESSING, session, {user: OPERATOR, pass: PASSWORD});
        elevateOn(PROCESSING, session, PASSWORD).then(result => expect(result.success).to.eq(true));
        expectIdentityOn(BROWSING, session, 'root');

        linkOn(BROWSING, 'cut').then(output => expect(output).to.contain('STATE=UNAVAILABLE'));

        expectIdentityOn(BROWSING, session, OPERATOR);
        expectIdentityOn(PROCESSING, session, 'root');
        elevateOn(BROWSING, session, PASSWORD).then(result => expect(result.error).to.eq('CLUSTER_UNAVAILABLE'));
        expectAuditOn(BROWSING, 'CLUSTER_UNAVAILABLE reason=NO_TOPIC_SERVICE');
        settingsOn(BROWSING).then(settings => expect(settings.clusterState).to.eq('UNAVAILABLE'));

        linkOn(BROWSING, 'link').then(output => expect(output).to.match(/STATE=(STARTING|READY)/));

        eventuallyIdentityOn(BROWSING, session, 'root');
        expectAuditOn(BROWSING, 'CLUSTER_AVAILABLE elevations are honoured again on this node');
        settingsOn(BROWSING).then(settings => expect(settings.clusterState).to.eq('READY'));
    });

    it('ends on a node that missed a revocation the elevation that it still honoured, within the timer', () => {
        signIn(BROWSING, session, {user: OPERATOR, pass: PASSWORD});
        elevateOn(BROWSING, session, PASSWORD).then(result => expect(result.success).to.eq(true));
        expectIdentityOn(BROWSING, session, 'root');
        linkOn(BROWSING, 'detach').then(output => expect(output).to.contain('STATE=READY'));

        karafOn(PROCESSING, 'sudo:revoke-all');

        // No request of the session goes to the processing node now: that node would end the
        // elevation in the shared session, and the browsing node would read the session without it.
        expectAuditOn(PROCESSING, `silent=[${BROWSING.id}]`);
        expectIdentityOn(BROWSING, session, 'root');
        linkOn(BROWSING, 'reattach').then(output => {
            const listener = (/LISTENER=(\S+)/.exec(output) ?? ['', ''])[1];
            expect(listener, 'the listener of the script').not.to.eq('');
            // The timer of the processing node brings the epoch that the browsing node missed.
            eventuallyIdentityOn(BROWSING, session, OPERATOR, HEARTBEAT_PATIENCE_MS);
            expectAuditOn(BROWSING, `ELEVATIONS_ENDED via=cluster node=${PROCESSING.id} reason=sync`);
            linkOn(BROWSING, 'reset', listener);
            expectIdentityOn(PROCESSING, session, OPERATOR);
        });
    });
});
