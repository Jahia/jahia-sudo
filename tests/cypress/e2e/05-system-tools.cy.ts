import {createUser, deleteUser} from '@jahia/cypress';
import {
    ADDRESS_INSIDE,
    CLIENT_ADDRESS_HEADER,
    configureSudo,
    dropElevation,
    elevate,
    expectIdentity,
    expectSystemToolsClosed,
    expectSystemToolsOpen,
    FROM_INSIDE,
    resetSudo,
    signIn,
    USER_PASSWORD,
    withRootHelpers
} from './utils/sudo';

const OPERATOR = 'sudo-e2e-toolsmith';
const ROOT = 'root';
const GUEST = 'guest';

const RULES: Record<string, string> = {
    enabled: 'true',
    'rule.operators.users': OPERATOR
};
/** Root is refused, except from one address that no machine of the stack has. */
const ROOT_DENIED: Record<string, string> = {
    ...RULES,
    rootLogin: 'deny',
    'rootLogin.allowedIps': ADDRESS_INSIDE,
    'rootLogin.clientIpHeader': CLIENT_ADDRESS_HEADER
};

const rootPassword = (): string => Cypress.env('SUPER_USER_PASSWORD');

/**
 * Jahia guards the system tools with its own access check, which runs before the session filter.
 * On some versions of Jahia, that check keeps the user it accepted in the HTTP session and does
 * not ask again on the next requests. These specs check that the tools follow the elevation and
 * the block of root on every request.
 */
describe('Sudo for Jahia - the system tools follow the identity of each request', () => {
    before(() => {
        resetSudo();
        withRootHelpers(() => {
            deleteUser(OPERATOR);
            createUser(OPERATOR, USER_PASSWORD);
        });
    });

    beforeEach(() => {
        configureSudo(RULES).then(output => expect(output).to.contain('RULES=1'));
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        withRootHelpers(() => deleteUser(OPERATOR));
    });

    it('opens the system tools during an elevation, and closes them when the user ends it', () => {
        cy.login(OPERATOR, USER_PASSWORD);
        elevate(USER_PASSWORD).then(result => expect(result.error, 'error of the elevation').to.eq(null));
        expectSystemToolsOpen();

        dropElevation().then(result => expect(result.success, 'end of the elevation').to.eq(true));

        expectSystemToolsClosed();
        expectIdentity(OPERATOR);
    });

    it('closes the system tools when the configuration ends every elevation', () => {
        cy.login(OPERATOR, USER_PASSWORD);
        elevate(USER_PASSWORD).then(result => expect(result.error, 'error of the elevation').to.eq(null));
        expectSystemToolsOpen();

        configureSudo(RULES);

        expectSystemToolsClosed();
    });

    it('opens the system tools during an elevation that follows a refused visit', () => {
        cy.login(OPERATOR, USER_PASSWORD);
        expectSystemToolsClosed();

        elevate(USER_PASSWORD).then(result => expect(result.error, 'error of the elevation').to.eq(null));

        expectSystemToolsOpen();
    });

    it('refuses the system tools to a session of root when a request comes from another address', () => {
        configureSudo(ROOT_DENIED).then(output => expect(output).to.contain('ROOT_DENIED=true'));
        signIn(ROOT, rootPassword(), FROM_INSIDE);
        expectSystemToolsOpen({headers: FROM_INSIDE});

        expectSystemToolsClosed();

        expectIdentity(GUEST, {headers: FROM_INSIDE});
    });
});
