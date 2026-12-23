import {
    BROWSING,
    configureCluster,
    dropOn,
    elevateOn,
    expectAuditOn,
    expectIdentityOn,
    karafOn,
    newSession,
    PROCESSING,
    Session,
    signIn,
    statusOn
} from './utils/cluster';
import {createAccounts, OPERATOR, PASSWORD, RULES} from './utils/accounts';

// The server keeps the count of the wrong proofs for some minutes: each run has its own user.
const CLUMSY = `sudo-cluster-clumsy-${Date.now()}`;
const SHORTEST_DURATION_SECONDS = 30;

describe('Sudo in a cluster - an elevation follows its session from node to node', () => {
    let session: Session;

    before(() => {
        createAccounts([CLUMSY]);
    });

    beforeEach(() => {
        configureCluster({...RULES, 'rule.operators.users': `${OPERATOR}, ${CLUMSY}`});
        session = newSession();
    });

    it('honours on the browsing node an elevation granted on the processing node, and ends it from there', () => {
        signIn(PROCESSING, session, {user: OPERATOR, pass: PASSWORD});
        expectIdentityOn(BROWSING, session, OPERATOR);

        elevateOn(PROCESSING, session, PASSWORD).then(result => {
            expect(result.error).to.eq(null);
            expect(result.status.targetUser).to.eq('root');
        });

        expectIdentityOn(BROWSING, session, 'root');
        statusOn(BROWSING, session).then(status => {
            expect(status.elevated).to.eq(true);
            expect(status.realUser).to.eq(OPERATOR);
        });

        dropOn(BROWSING, session).then(result => expect(result.status.elevated).to.eq(false));
        expectIdentityOn(PROCESSING, session, OPERATOR);
        statusOn(PROCESSING, session).then(status => expect(status.elevated).to.eq(false));
    });

    it('ends the elevation on every node when it expires', () => {
        configureCluster({
            ...RULES,
            'rule.operators.users': `${OPERATOR}, ${CLUMSY}`,
            'elevation.durationSeconds': String(SHORTEST_DURATION_SECONDS)
        });
        signIn(BROWSING, session, {user: OPERATOR, pass: PASSWORD});
        elevateOn(BROWSING, session, PASSWORD).then(result => expect(result.success).to.eq(true));
        expectIdentityOn(PROCESSING, session, 'root');

        // The elevation lasts the shortest time that the module allows: the spec waits for its end.
        cy.wait((SHORTEST_DURATION_SECONDS + 2) * 1000);

        expectIdentityOn(PROCESSING, session, OPERATOR);
        expectIdentityOn(BROWSING, session, OPERATOR);
    });

    it('ends on the browsing node an elevation in use when revoke-all runs on the processing node', () => {
        signIn(BROWSING, session, {user: OPERATOR, pass: PASSWORD});
        elevateOn(BROWSING, session, PASSWORD).then(result => expect(result.success).to.eq(true));
        expectIdentityOn(BROWSING, session, 'root');

        karafOn(PROCESSING, 'sudo:revoke-all');

        expectIdentityOn(BROWSING, session, OPERATOR);
        expectIdentityOn(PROCESSING, session, OPERATOR);
        expectAuditOn(PROCESSING, `REVOKED_ALL via=command node=${PROCESSING.id}`);
        expectAuditOn(BROWSING, `REVOKED_ALL via=cluster node=${PROCESSING.id}`);

        // A new elevation after the revocation is honoured again on both nodes.
        elevateOn(BROWSING, session, PASSWORD).then(result => expect(result.success).to.eq(true));
        expectIdentityOn(PROCESSING, session, 'root');
    });

    it('counts on every node the wrong proofs given to either node', () => {
        configureCluster({
            ...RULES,
            'rule.operators.users': `${OPERATOR}, ${CLUMSY}`,
            'elevation.maxAttempts': '3'
        });
        signIn(PROCESSING, session, {user: CLUMSY, pass: PASSWORD});

        elevateOn(PROCESSING, session, 'wrong-1').then(result => expect(result.error).to.eq('PROOF_FAILED'));
        elevateOn(BROWSING, session, 'wrong-2').then(result => expect(result.error).to.eq('PROOF_FAILED'));
        elevateOn(PROCESSING, session, 'wrong-3').then(result => expect(result.error).to.eq('PROOF_FAILED'));

        elevateOn(BROWSING, session, PASSWORD).then(result => expect(result.error).to.eq('THROTTLED'));
        elevateOn(PROCESSING, session, PASSWORD).then(result => expect(result.error).to.eq('THROTTLED'));
        expectIdentityOn(BROWSING, session, CLUMSY);
        expectAuditOn(BROWSING, `PROOF_FAILURE_COUNTED via=cluster node=${PROCESSING.id}`);
    });
});
