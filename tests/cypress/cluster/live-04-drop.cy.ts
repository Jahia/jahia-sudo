import {
    BROWSING,
    configureCluster,
    dropOn,
    elevateOn,
    expectAuditOn,
    expectIdentityOn,
    groovyOn,
    JahiaNode,
    newSession,
    PROCESSING,
    Session,
    signIn
} from './utils/cluster';
import {OPERATOR, PASSWORD, RULES} from './utils/accounts';

const SESSION_COOKIE = 'DISTRIBUTED_JSESSIONID';
const RECORD_SCRIPT = 'groovy/sessionRecord.groovy';
const FOUND = 'FOUND=';

/** The key of the session in the shared map: the cookie without the name of the node after the dot. */
const sessionIdOf = (session: Session): string => {
    const cookie = session.cookies[SESSION_COOKIE];
    expect(cookie, `cookie ${SESSION_COOKIE}`).to.be.a('string');
    return cookie.split('.')[0];
};

const recordOf = (output: string): string => {
    const line = output.split('\n').find(candidate => candidate.startsWith(FOUND));
    return line ? line.substring(FOUND.length) : '';
};

/** @returns the record of the elevation in the shared session, as the node reads it; "none" when there is none */
const readRecordOn = (node: JahiaNode, session: Session): Cypress.Chainable<string> =>
    cy
        .then(() =>
            groovyOn(node, RECORD_SCRIPT, {
                SUDO_SESSION_KEY: sessionIdOf(session),
                SUDO_RECORD_ACTION: 'read',
                SUDO_RECORD_VALUE: ''
            })
        )
        .then(output => recordOf(output));

/** Writes the whole session back with this record, as a request that read the session before the drop. */
const writeRecordBackOn = (node: JahiaNode, session: Session, record: string): Cypress.Chainable<string> =>
    cy
        .then(() =>
            groovyOn(node, RECORD_SCRIPT, {
                SUDO_SESSION_KEY: sessionIdOf(session),
                SUDO_RECORD_ACTION: 'write',
                SUDO_RECORD_VALUE: record
            })
        )
        .then(output => recordOf(output));

describe('Sudo in a cluster - a drop on one node stays a drop on the other', () => {
    let session: Session;

    beforeEach(() => {
        configureCluster(RULES);
        session = newSession();
    });

    it('refuses on both nodes an elevation that a later write of the session brings back after a drop', () => {
        signIn(PROCESSING, session, {user: OPERATOR, pass: PASSWORD});
        elevateOn(PROCESSING, session, PASSWORD).then(result => expect(result.success).to.eq(true));
        expectIdentityOn(BROWSING, session, 'root');

        readRecordOn(PROCESSING, session).then(record => {
            expect(record, 'record of the elevation').to.match(/^v3\|/);

            dropOn(BROWSING, session).then(result => expect(result.status.elevated).to.eq(false));
            readRecordOn(PROCESSING, session).then(after => expect(after, 'record after the drop').to.eq('none'));

            // A request that read the session before the drop writes it back after the drop.
            writeRecordBackOn(PROCESSING, session, record).then(back =>
                expect(back, 'record written back').to.eq(record)
            );
        });

        expectIdentityOn(PROCESSING, session, OPERATOR);
        expectIdentityOn(BROWSING, session, OPERATOR);
        readRecordOn(BROWSING, session).then(record => expect(record, 'record once refused').to.eq('none'));
        expectAuditOn(PROCESSING, `ELEVATION_ENDED via=cluster node=${BROWSING.id}`);
        expectAuditOn(PROCESSING, `ENDED_ELEVATION_REFUSED user=${OPERATOR} target=/users/root`);

        // The end names this elevation only: a new elevation of the same session is honoured on both nodes.
        elevateOn(BROWSING, session, PASSWORD).then(result => expect(result.success).to.eq(true));
        expectIdentityOn(PROCESSING, session, 'root');
        dropOn(PROCESSING, session).then(result => expect(result.status.elevated).to.eq(false));
        expectIdentityOn(BROWSING, session, OPERATOR);
    });
});
