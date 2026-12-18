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
    Sender,
    setSudoProperty,
    USER_PASSWORD,
    whoAmI,
    withRootHelpers
} from './utils/sudo';

const OPERATOR = 'sudo-e2e-rescuer';
const ROOT = 'root';
const GUEST = 'guest';

const DENIED: Record<string, string> = {
    enabled: 'true',
    rootLogin: 'deny',
    'rootLogin.allowedIps': ADDRESS_INSIDE,
    'rule.operators.users': OPERATOR
};
/** The place of the address in the header has a value that the module cannot read. */
const WITH_A_TYPO: Record<string, string> = {
    ...DENIED,
    'rootLogin.clientIpHeader': CLIENT_ADDRESS_HEADER,
    'rootLogin.clientIpPosition': 'middle'
};
/** What a machine with a private address sends to make Tomcat give the allowed address. */
const FORGED: Record<string, string> = {[HEADER_OF_TOMCAT]: ADDRESS_INSIDE};
/** The operator names the header that the valve of Tomcat reads before the module. */
const WITH_THE_HEADER_OF_TOMCAT: Record<string, string> = {...DENIED, 'rootLogin.clientIpHeader': HEADER_OF_TOMCAT};
/**
 * Tomcat takes the last address for the address of the peer, and leaves the first one in the
 * header. The first one is in the allow-list, and a client can write it.
 */
const LEFT_BY_TOMCAT: Record<string, string> = {[HEADER_OF_TOMCAT]: `${ADDRESS_INSIDE}, ${ADDRESS_OUTSIDE}`};

const WAIT_FOR_THE_CONFIGURATION_MS = 15000;

const rootPassword = (): string => Cypress.env('SUPER_USER_PASSWORD');
const rootAuth = (): Credentials => ({user: ROOT, pass: rootPassword()});

/** Runs an action as root through an elevation: the way that stays open when root cannot sign in. */
const duringAnElevation = (action: () => void): void => {
    cy.clearCookies();
    cy.login(OPERATOR, USER_PASSWORD);
    elevate(USER_PASSWORD).then(result => expect(result.error, 'error of the elevation').to.eq(null));
    action();
    cy.clearCookies();
};

/** The module reads a change of its configuration a moment after the change. */
const waitUntilRootSignsIn = (sender: Sender): void => {
    cy.waitUntil(() => cy.clearCookies().then(() => whoAmI(sender).then(name => name === ROOT)), {
        timeout: WAIT_FOR_THE_CONFIGURATION_MS,
        interval: 500,
        errorMsg: 'root did not get its access back'
    });
    cy.clearCookies();
};

/**
 * In this spec, root is refused from every address that the stack can use. The helpers of the
 * specs act as root, so each test gets the access of root back through an elevation, as an
 * operator does on a real server.
 */
describe('Sudo for Jahia - root is locked out and a user opens the door again', () => {
    before(() => {
        resetSudo();
        withRootHelpers(() => {
            deleteUser(OPERATOR);
            createUser(OPERATOR, USER_PASSWORD);
        });
    });

    afterEach(() => {
        duringAnElevation(() => setSudoProperty('rootLogin', 'allow'));
        waitUntilRootSignsIn({auth: rootAuth()});
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        withRootHelpers(() => deleteUser(OPERATOR));
    });

    it('allows no address while it cannot read where the address is, until a user fixes the value', () => {
        configureSudo(WITH_A_TYPO).then(output => {
            expect(output).to.contain('ROOT_DENIED=true');
            expect(output).to.match(/WARNING: .*rootLogin\.clientIpPosition/);
        });

        expectIdentity(GUEST, {headers: FROM_INSIDE, auth: rootAuth()});

        duringAnElevation(() => setSudoProperty('rootLogin.clientIpPosition', 'last'));

        waitUntilRootSignsIn({headers: FROM_INSIDE, auth: rootAuth()});
        expectIdentity(GUEST, {auth: rootAuth()});
    });

    it('does not know an address that Tomcat can have read in X-Forwarded-For, unless the operator trusts Tomcat', () => {
        // No header is named: the address is the one that Tomcat gives.
        configureSudo(DENIED).then(output => {
            expect(output).to.contain('ROOT_DENIED=true');
            expect(output).to.contain('WARNINGS=0');
        });

        // The Cypress container has a private address, so Tomcat takes the address of this header
        // for the address of the peer.
        expectIdentity(GUEST, {headers: FORGED, auth: rootAuth()});
        cy.clearCookies();
        // The module cannot tell that request from this one, so it knows no address for both.
        expectIdentity(GUEST, {auth: rootAuth()});

        duringAnElevation(() => setSudoProperty('rootLogin.trustContainerAddress', 'true'));

        // The risk of this setting: a machine with a private address chooses its address.
        waitUntilRootSignsIn({headers: FORGED, auth: rootAuth()});
        // Without the header, the address is the one of the Cypress container, which is not allowed.
        expectIdentity(GUEST, {auth: rootAuth()});
    });

    it('asks Tomcat which header its valve reads, and reads no address in that header', () => {
        // The warning exists only if Tomcat answered: the module does not guess the name here.
        configureSudo(WITH_THE_HEADER_OF_TOMCAT).then(output => {
            expect(output).to.contain('ROOT_DENIED=true');
            expect(output).to.contain('WARNINGS=1');
            expect(output).to.match(/WARNING: .*rootLogin\.clientIpHeader.*X-Forwarded-For.*servlet container/);
        });

        expectIdentity(GUEST, {headers: LEFT_BY_TOMCAT, auth: rootAuth()});
        cy.clearCookies();
        expectIdentity(GUEST, {headers: FORGED, auth: rootAuth()});
    });
});
