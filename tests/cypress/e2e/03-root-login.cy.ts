import {createUser, deleteUser} from '@jahia/cypress';
import {
    ADDRESS_INSIDE,
    ADDRESS_OUTSIDE,
    CLIENT_ADDRESS_HEADER,
    configureSudo,
    Credentials,
    elevate,
    expectIdentity,
    FROM_INSIDE,
    HEADER_OF_TOMCAT,
    resetSudo,
    signIn,
    USER_PASSWORD,
    withRootHelpers
} from './utils/sudo';

const OPERATOR = 'sudo-e2e-gatekeeper';
const ROOT = 'root';
const GUEST = 'guest';

/**
 * Root is refused, except from one address that no machine of the stack has. The address of a
 * client is the last one of a header that the specs write, as a reverse proxy does. A request
 * without that header comes from the address of the Cypress container, which is not allowed.
 */
const DENY_WITHOUT_RULE: Record<string, string> = {
    enabled: 'true',
    rootLogin: 'deny',
    'rootLogin.allowedIps': ADDRESS_INSIDE,
    'rootLogin.clientIpHeader': CLIENT_ADDRESS_HEADER
};
const ROOT_DENIED: Record<string, string> = {...DENY_WITHOUT_RULE, 'rule.operators.users': OPERATOR};

const rootPassword = (): string => Cypress.env('SUPER_USER_PASSWORD');
const rootAuth = (): Credentials => ({user: ROOT, pass: rootPassword()});

describe('Sudo for Jahia - direct login of root', () => {
    before(() => {
        resetSudo();
        withRootHelpers(() => {
            deleteUser(OPERATOR);
            createUser(OPERATOR, USER_PASSWORD);
        });
    });

    beforeEach(() => {
        configureSudo(ROOT_DENIED).then(output => {
            expect(output).to.contain('ROOT_DENIED=true');
            expect(output).to.contain('WARNINGS=0');
        });
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        withRootHelpers(() => deleteUser(OPERATOR));
    });

    it('lets root sign in from an address of the allow-list', () => {
        signIn(ROOT, rootPassword(), FROM_INSIDE);

        expectIdentity(ROOT, {headers: FROM_INSIDE});
    });

    it('refuses the login form of root from another address, as it refuses a wrong password', () => {
        signIn(ROOT, 'not-the-password', FROM_INSIDE).then(wrongPassword => {
            signIn(ROOT, rootPassword()).then(refused => {
                expect(refused.status, 'HTTP status of the refusal').to.eq(wrongPassword.status);
                expect(refused.headers.location, 'redirection of the refusal').to.eq(wrongPassword.headers.location);
            });
        });

        expectIdentity(GUEST);
        expectIdentity(GUEST, {headers: FROM_INSIDE});
    });

    it('refuses the Basic header of root from another address', () => {
        expectIdentity(GUEST, {auth: rootAuth()});

        cy.clearCookies();
        expectIdentity(ROOT, {headers: FROM_INSIDE, auth: rootAuth()});
    });

    it('ends a session of root when one of its requests comes from another address', () => {
        signIn(ROOT, rootPassword(), FROM_INSIDE);
        expectIdentity(ROOT, {headers: FROM_INSIDE});

        expectIdentity(GUEST);

        expectIdentity(GUEST, {headers: FROM_INSIDE});
    });

    it('reads the last address of the header: what the client wrote before it does not count', () => {
        const forged = {[CLIENT_ADDRESS_HEADER]: `${ADDRESS_INSIDE}, ${ADDRESS_OUTSIDE}`};
        const honest = {[CLIENT_ADDRESS_HEADER]: `${ADDRESS_OUTSIDE}, ${ADDRESS_INSIDE}`};

        expectIdentity(GUEST, {headers: forged, auth: rootAuth()});

        cy.clearCookies();
        expectIdentity(ROOT, {headers: honest, auth: rootAuth()});
    });

    it('reads the first address of the header when the operator asks for it', () => {
        configureSudo({...ROOT_DENIED, 'rootLogin.clientIpPosition': 'first'}).then(output => {
            expect(output).to.contain('WARNINGS=0');
        });
        const fromInside = {[CLIENT_ADDRESS_HEADER]: `${ADDRESS_INSIDE}, ${ADDRESS_OUTSIDE}`};
        const fromOutside = {[CLIENT_ADDRESS_HEADER]: `${ADDRESS_OUTSIDE}, ${ADDRESS_INSIDE}`};

        expectIdentity(GUEST, {headers: fromOutside, auth: rootAuth()});

        cy.clearCookies();
        expectIdentity(ROOT, {headers: fromInside, auth: rootAuth()});
    });

    it('reads the header that the operator named, and no other header', () => {
        // Tomcat puts this address in the place of the address of the peer. The module must not
        // take it for the address of a client: the header of the operator is the only source.
        expectIdentity(GUEST, {headers: {[HEADER_OF_TOMCAT]: ADDRESS_INSIDE}, auth: rootAuth()});

        // The same credentials open the door with the header of the operator, whatever address
        // Tomcat read in its own header.
        cy.clearCookies();
        expectIdentity(ROOT, {headers: {...FROM_INSIDE, [HEADER_OF_TOMCAT]: ADDRESS_OUTSIDE}, auth: rootAuth()});
    });

    it('leaves the other users alone, wherever they come from', () => {
        cy.login(OPERATOR, USER_PASSWORD);

        expectIdentity(OPERATOR);
    });

    it('still lets a user that a rule names become root, from an address that root cannot use', () => {
        cy.login(OPERATOR, USER_PASSWORD);

        elevate(USER_PASSWORD).then(result => {
            expect(result.error).to.eq(null);
            expect(result.status.targetUser).to.eq(ROOT);
        });

        expectIdentity(ROOT);
    });

    it('keeps the door open when no rule leads to root: deny is ignored, with a warning', () => {
        configureSudo(DENY_WITHOUT_RULE).then(output => {
            expect(output).to.contain('ROOT_DENIED=false');
            expect(output).to.match(/WARNING: .*deny' is ignored/);
        });

        expectIdentity(ROOT, {auth: rootAuth()});
    });
});
