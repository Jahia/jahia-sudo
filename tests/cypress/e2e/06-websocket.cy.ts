import {addUserToGroup, createUser, deleteUser} from '@jahia/cypress';
import {
    closeSocket,
    configureSudo,
    dropElevation,
    elevate,
    expectIdentity,
    loadPageForSockets,
    openGraphqlSocket,
    resetSudo,
    tryGraphqlSocket,
    USER_PASSWORD,
    webSocketUsers,
    withRootHelpers
} from './utils/sudo';

/** A user of the group "privileged": every version of Jahia lets such a user open the GraphQL socket. */
const OPERATOR = 'sudo-e2e-socketeer';
/** A user outside that group: Jahia 8.2.4 and later refuse the GraphQL socket for such a user. */
const PLAIN_OPERATOR = 'sudo-e2e-plainsocketeer';
const PRIVILEGED_GROUP = 'privileged';
const ROOT = 'root';
/** The close code of a socket that the server refuses for its policy. */
const POLICY_VIOLATION = 1008;

const RULES: Record<string, string> = {
    enabled: 'true',
    'rule.operators.users': `${OPERATOR}, ${PLAIN_OPERATOR}`
};

/**
 * The GraphQL endpoint of Jahia copies the user of the handshake into the WebSocket and keeps it
 * until the socket closes. No later request goes through the module, so a socket that opened as
 * the target account would go on acting as that account after the elevation ended.
 *
 * The specs read the user that the server holds for each socket, so they tell the same story on
 * every version of Jahia:
 * - a user that the server accepts holds that user, never the target account;
 * - a user that the server refuses (Jahia 8.2.4 and later, for a user outside the group
 *   "privileged") gets no socket during the elevation either: the elevation does not open the
 *   endpoint to him.
 */
describe('Sudo for Jahia - a WebSocket never holds the target account', () => {
    const sockets: WebSocket[] = [];
    // The server lists the sockets of every spec: each run tells its own sockets apart.
    const marker = (name: string): string => `sudo-e2e=${name}-${Date.now()}`;

    before(() => {
        resetSudo();
        withRootHelpers(() => {
            [OPERATOR, PLAIN_OPERATOR].forEach(user => {
                deleteUser(user);
                createUser(user, USER_PASSWORD);
            });
            addUserToGroup(OPERATOR, PRIVILEGED_GROUP);
        });
    });

    beforeEach(() => {
        configureSudo(RULES).then(output => expect(output).to.contain('RULES=1'));
        cy.clearCookies();
        loadPageForSockets();
    });

    afterEach(() => {
        sockets.splice(0).forEach(closeSocket);
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        withRootHelpers(() => [OPERATOR, PLAIN_OPERATOR].forEach(user => deleteUser(user)));
    });

    it('opens a socket for the real user during an elevation, so the pages of Jahia keep working', () => {
        const during = marker('during');
        cy.login(OPERATOR, USER_PASSWORD);
        elevate(USER_PASSWORD).then(result => expect(result.error, 'error of the elevation').to.eq(null));
        expectIdentity(ROOT);

        openGraphqlSocket(during).then(socket => sockets.push(socket));

        webSocketUsers().then(users =>
            expect(users[during], 'user of the socket opened during the elevation').to.eq(OPERATOR)
        );
    });

    it('does not let a socket opened during an elevation keep the target account after the elevation ends', () => {
        const during = marker('during');
        const after = marker('after');
        cy.login(OPERATOR, USER_PASSWORD);
        elevate(USER_PASSWORD).then(result => expect(result.error, 'error of the elevation').to.eq(null));
        openGraphqlSocket(during).then(socket => sockets.push(socket));

        dropElevation().then(result => expect(result.success, 'end of the elevation').to.eq(true));
        openGraphqlSocket(after).then(socket => sockets.push(socket));

        webSocketUsers().then(users => {
            expect(users[after], 'user of a socket opened after the elevation').to.eq(OPERATOR);
            expect(users[during], 'user of the socket opened during the elevation, once it ended').to.eq(OPERATOR);
        });
    });

    it('gives a user outside the group "privileged" no socket as the target account either', () => {
        const during = marker('during');
        cy.login(PLAIN_OPERATOR, USER_PASSWORD);
        elevate(USER_PASSWORD).then(result => expect(result.error, 'error of the elevation').to.eq(null));
        expectIdentity(ROOT);

        tryGraphqlSocket(during).then(outcome => {
            if (outcome.socket === null) {
                expect(outcome.closeCode, 'close code of the refused socket').to.eq(POLICY_VIOLATION);
            } else {
                sockets.push(outcome.socket);
            }

            webSocketUsers().then(users => {
                // Accepted: the socket holds the real user. Refused: the server holds no socket for it.
                // The target account is the defect, whichever way the version of Jahia decides.
                expect(users[during], 'user of the socket opened during the elevation').to.eq(
                    outcome.socket === null ? undefined : PLAIN_OPERATOR
                );
            });
        });
    });
});
