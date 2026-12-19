import {
    BROWSING,
    configureCluster,
    dropOn,
    elevateOn,
    eventuallyIdentityOn,
    expectAuditOn,
    groovyOn,
    JahiaNode,
    karafOn,
    newSession,
    PROCESSING,
    Session,
    signIn
} from './utils/cluster';
import {createAccounts, OPERATOR, PASSWORD, RULES} from './utils/accounts';
import {ADDRESS_INSIDE, ADDRESS_OUTSIDE, HEADER_OF_TOMCAT} from '../e2e/utils/sudo';

/**
 * The module keeps the grants of a user across a restart, by the JCR path of the user. Each run
 * has its own user, so that a run never meets the budget that an earlier run used.
 */
const TRAVELLER = `sudo-cluster-traveller-${Date.now()}`;
/** The grants of one user in the window of the budget. */
const MAX_GRANTS = 10;
/**
 * Every private network, where the Cypress container is, and the address that the helpers of the
 * e2e specs give: the helpers of root still work while deny applies.
 */
const ALLOWED = `10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, ${ADDRESS_INSIDE}`;

/**
 * Root is denied outside the allowed addresses, and a rule gives root, so deny applies. The module
 * takes the address that the RemoteIpValve of Tomcat gives: a request from the Cypress container
 * comes from a private address, and a request with X-Forwarded-For comes from the address in it.
 */
const DENY_WITH_ADDRESSES: Record<string, string> = {
    ...RULES,
    rootLogin: 'deny',
    'rootLogin.allowedIps': ALLOWED,
    'rootLogin.trustContainerAddress': 'true'
};

/** Cuts or restores the link of the module to the topic of the cluster on one node; the module ships no hook. */
const linkOn = (node: JahiaNode, action: string): Cypress.Chainable<string> =>
    groovyOn(node, 'groovy/clusterLink.groovy', {LINK_ACTION: action, LISTENER_ID: ''});

/** @returns the user that the node sees for a Basic header of root, sent with these headers */
const rootIdentityOn = (node: JahiaNode, headers: Record<string, string>): Cypress.Chainable<string> => {
    cy.clearAllCookies({log: false});
    return cy
        .request<{data?: {currentUser?: {name?: string}}}>({
            method: 'POST',
            url: `${node.url}/modules/graphql`,
            headers: {Origin: node.url, ...headers},
            body: {query: 'query { currentUser { name } }'},
            auth: {user: 'root', pass: Cypress.env('SUPER_USER_PASSWORD') as string},
            failOnStatusCode: false
        })
        .then(response => {
            expect(response.status, `HTTP status of the identity query on the ${node.label}`).to.eq(200);
            return response.body.data.currentUser.name;
        });
};

describe('Sudo in a cluster - the budget of grants and the login of root while a node is cut off', () => {
    let session: Session;

    before(() => {
        createAccounts([TRAVELLER]);
        linkOn(BROWSING, 'heal');
    });

    after(() => {
        linkOn(BROWSING, 'heal');
        configureCluster(RULES);
    });

    beforeEach(() => {
        session = newSession();
    });

    it('counts one budget for a user who goes from node to node, which revoke-all gives back', () => {
        configureCluster({...RULES, 'rule.operators.users': `${OPERATOR}, ${TRAVELLER}`});
        signIn(PROCESSING, session, {user: TRAVELLER, pass: PASSWORD});
        for (let round = 1; round <= MAX_GRANTS; round++) {
            const node = round % 2 === 0 ? BROWSING : PROCESSING;
            // An elevation and its end give the session a new identifier, which the other node learns a bit later.
            eventuallyIdentityOn(node, session, TRAVELLER);
            elevateOn(node, session, PASSWORD).then(result => {
                expect(result.error, `error of the elevation ${round} on the ${node.label}`).to.eq(null);
                expect(result.success, `elevation ${round} on the ${node.label}`).to.eq(true);
            });
            dropOn(node, session).then(result => expect(result.success, `end ${round}`).to.eq(true));
        }

        [PROCESSING, BROWSING].forEach(node => {
            eventuallyIdentityOn(node, session, TRAVELLER);
            elevateOn(node, session, PASSWORD).then(result => {
                expect(result.success, `elevation beyond the budget on the ${node.label}`).to.eq(false);
                expect(result.error, `error beyond the budget on the ${node.label}`).to.eq('ELEVATION_LIMIT');
            });
        });
        expectAuditOn(BROWSING, `REFUSED reason=ELEVATION_LIMIT user=${TRAVELLER} `);

        // The emergency command gives the budget back on every node that hears the revocation.
        karafOn(PROCESSING, 'sudo:revoke-all');
        expectAuditOn(BROWSING, `REVOKED_ALL via=cluster node=${PROCESSING.id}`);
        [BROWSING, PROCESSING].forEach(node => {
            eventuallyIdentityOn(node, session, TRAVELLER);
            elevateOn(node, session, PASSWORD).then(result => {
                expect(result.error, `error of the elevation after revoke-all on the ${node.label}`).to.eq(null);
                expect(result.success, `elevation after revoke-all on the ${node.label}`).to.eq(true);
            });
            dropOn(node, session).then(result => expect(result.success, `end on the ${node.label}`).to.eq(true));
        });
    });

    it('keeps deny with its allowed addresses on a node that cannot hear the other nodes', () => {
        configureCluster(DENY_WITH_ADDRESSES);
        const outside = {[HEADER_OF_TOMCAT]: ADDRESS_OUTSIDE};
        rootIdentityOn(BROWSING, outside).then(name => expect(name, 'root from outside, linked').to.eq('guest'));

        linkOn(BROWSING, 'cut').then(output => expect(output).to.contain('STATE=UNAVAILABLE'));
        expectAuditOn(BROWSING, 'CLUSTER_UNAVAILABLE reason=NO_TOPIC_SERVICE root-login=deny-kept');
        rootIdentityOn(BROWSING, outside).then(name => expect(name, 'root from outside, cut off').to.eq('guest'));
        rootIdentityOn(BROWSING, {}).then(name => expect(name, 'root from an allowed address, cut off').to.eq('root'));

        linkOn(BROWSING, 'link').then(output => expect(output).to.match(/STATE=(STARTING|READY)/));
        rootIdentityOn(BROWSING, outside).then(name => expect(name, 'root from outside, linked again').to.eq('guest'));
    });
});
