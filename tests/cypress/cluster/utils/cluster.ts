/**
 * Helpers of the cluster specs. The specs talk to each node by its own address, as a load
 * balancer would send the requests of one HTTP session to either node. distributed-sessions
 * shares the session between the nodes: the specs keep its cookie and send it to the node that
 * they choose.
 */
import {Credentials, GraphqlBody, QUERY_STATUS, SudoResult, SudoStatus} from '../../e2e/utils/sudo';
import {Settings, SettingsInput, toInput} from '../../e2e/utils/settings';

export interface JahiaNode {
    /** A word for the messages of the specs. */
    label: string;
    url: string;
    /** The identifier of the node in the cluster (cluster.node.serverId). */
    id: string;
}

/** The cookies of one HTTP session, by their names. The specs send them to either node. */
export interface Session {
    cookies: Record<string, string>;
}

const env = (name: string, fallback: string): string => (Cypress.env(name) as string | undefined) || fallback;

export const PROCESSING: JahiaNode = {
    label: 'processing node',
    url: env('JAHIA_PROCESSING_URL', 'http://jahia:8080'),
    id: env('PROCESSING_NODE_ID', 'sudo-processing')
};
export const BROWSING: JahiaNode = {
    label: 'browsing node',
    url: env('JAHIA_BROWSING_URL', 'http://jahia-browsing:8080'),
    id: env('BROWSING_NODE_ID', 'sudo-browsing')
};

/** A replicated change reaches the other node in a few seconds. */
export const REPLICATION_PATIENCE_MS = 30000;
const POLL_MS = 1000;

const rootOf = (node: JahiaNode) => ({
    url: node.url,
    username: 'root',
    password: Cypress.env('SUPER_USER_PASSWORD') as string
});

export const newSession = (): Session => ({cookies: {}});

const hostOf = (node: JahiaNode): string => new URL(node.url).hostname;

/**
 * Puts the cookies of the session in the browser, for the host of the node only. It reads the
 * session when Cypress runs the command, after the requests queued before it.
 */
const restore = (node: JahiaNode, session: Session): void => {
    cy.clearAllCookies({log: false});
    cy.then(() => {
        Object.entries(session.cookies).forEach(([name, value]) => {
            cy.setCookie(name, value, {domain: hostOf(node), path: '/', log: false});
        });
    });
};

/** Keeps the cookies that the node set: an elevation gives the session a new identifier. */
const keep = (node: JahiaNode, session: Session): void => {
    cy.getAllCookies({log: false}).then(cookies => {
        cookies
            .filter(cookie => cookie.domain.replace(/^\./, '') === hostOf(node))
            .forEach(cookie => {
                session.cookies[cookie.name] = cookie.value;
            });
    });
    cy.clearAllCookies({log: false});
};

/**
 * Sends one request of the session to a node. The browser holds the cookies of the session for
 * the time of the request only, so that a cookie of one node never goes to the other by chance.
 */
const send = <T>(node: JahiaNode, session: Session, options: Partial<Cypress.RequestOptions>) => {
    restore(node, session);
    return cy
        .request<T>({
            ...options,
            url: `${node.url}${options.url}`,
            followRedirect: false,
            failOnStatusCode: false
        })
        .then(response => {
            keep(node, session);
            return cy.wrap(response, {log: false});
        });
};

/**
 * Signs the user in on the node, through the login form. Both nodes must see the user at once:
 * distributed-sessions saves the session before the response leaves the node. The user must exist
 * on every node first, see waitForUserOnEveryNode.
 *
 * @param otherNode the node that must know the session too; null when it is stopped
 */
export const signIn = (
    node: JahiaNode,
    session: Session,
    account: Credentials,
    otherNode: JahiaNode | null = node === PROCESSING ? BROWSING : PROCESSING
): void => {
    const body = {username: account.user, password: account.pass};
    send(node, session, {method: 'POST', url: '/cms/login', form: true, body}).then(response =>
        expect(response.status, `HTTP status of the sign-in on the ${node.label}`).to.be.oneOf([200, 302])
    );
    expectIdentityOn(node, session, account.user);
    if (otherNode !== null) {
        expectIdentityOn(otherNode, session, account.user);
    }
};

/** Sends a GraphQL request of the session to the node, as a page of this node does. */
export const graphqlOn = (
    node: JahiaNode,
    session: Session,
    query: string,
    variables: Record<string, unknown> = {}
): Cypress.Chainable<Cypress.Response<GraphqlBody>> =>
    send<GraphqlBody>(node, session, {
        method: 'POST',
        url: '/modules/graphql',
        headers: {Origin: node.url},
        body: {query, variables}
    }) as unknown as Cypress.Chainable<Cypress.Response<GraphqlBody>>;

const dataOf = (response: Cypress.Response<GraphqlBody>, what: string) => {
    expect(response.status, `HTTP status of ${what}`).to.eq(200);
    expect(response.body.errors, `errors of ${what}`).to.eq(undefined);
    return response.body.data;
};

/** @returns the user that the node sees for the session */
export const whoAmIOn = (node: JahiaNode, session: Session): Cypress.Chainable<string> =>
    graphqlOn(node, session, 'query { currentUser { name } }').then(
        response => dataOf(response, `the identity query on the ${node.label}`).currentUser.name
    );

export const statusOn = (node: JahiaNode, session: Session): Cypress.Chainable<SudoStatus> =>
    graphqlOn(node, session, QUERY_STATUS).then(
        response => dataOf(response, `the status query on the ${node.label}`).sudo.status
    );

export const elevateOn = (node: JahiaNode, session: Session, value: string): Cypress.Chainable<SudoResult> =>
    graphqlOn(
        node,
        session,
        `mutation ($value: String!) { sudo { elevate(value: $value) {
            success error status { elevated realUser targetUser remainingSeconds } } } }`,
        {value}
    ).then(response => dataOf(response, `the elevation on the ${node.label}`).sudo.elevate);

export const dropOn = (node: JahiaNode, session: Session): Cypress.Chainable<SudoResult> =>
    graphqlOn(
        node,
        session,
        'mutation { sudo { drop { success error status { elevated realUser targetUser remainingSeconds } } } }'
    ).then(response => dataOf(response, `the end of the elevation on the ${node.label}`).sudo.drop);

/** Checks the user that the node sees for the session. */
export const expectIdentityOn = (node: JahiaNode, session: Session, expected: string): void => {
    whoAmIOn(node, session).then(name => expect(name, `user that the ${node.label} sees`).to.eq(expected));
};

/** Checks the user that the node sees for the session, until it is the expected one or the patience is over. */
export const eventuallyIdentityOn = (
    node: JahiaNode,
    session: Session,
    expected: string,
    patienceMs: number = REPLICATION_PATIENCE_MS
): void => {
    const deadline = Date.now() + patienceMs;
    const attempt = (): void => {
        whoAmIOn(node, session).then(name => {
            if (name === expected || Date.now() > deadline) {
                expect(name, `user that the ${node.label} sees`).to.eq(expected);
                return;
            }

            // The node has no event that Cypress could wait for: the spec asks again a bit later.
            // eslint-disable-next-line cypress/no-unnecessary-waiting
            cy.wait(POLL_MS, {log: false});
            attempt();
        });
    };

    attempt();
};

const resultOf = (response: unknown): string => {
    const first = Array.isArray(response) ? response[0] : response;
    return typeof first === 'string' ? first : JSON.stringify(first);
};

/** Runs a provisioning script as root on one node. */
const provisionOn = (node: JahiaNode, script: string, files: Array<Record<string, unknown>> = []) => {
    let output = '';
    cy.clearAllCookies({log: false});
    cy.runProvisioningScript({
        script: {fileContent: script, type: 'application/yaml'},
        files,
        jahiaServer: rootOf(node)
    }).then((response: unknown) => {
        output = resultOf(response);
    });
    return cy.then(() => output);
};

/** Runs a Groovy fixture as root on one node. */
export const groovyOn = (
    node: JahiaNode,
    scriptFile: string,
    replacements: Record<string, string> = {}
): Cypress.Chainable<string> =>
    provisionOn(node, `- executeScript: "${scriptFile}"`, [
        {fileName: scriptFile, replacements, type: 'text/plain', encoding: 'utf-8'}
    ]).then(output => {
        expect(output, `result of ${scriptFile} on the ${node.label}`).not.to.contain('SCRIPT_ERROR');
        return output;
    });

/** What a node knows of a user, read by groovy/userOnNode.groovy. */
interface UserOnNode {
    /** The path of the user in the JCR of the node, or "none". */
    jcr: string;
    /** The entry of the user path cache of Jahia: "absent", "found" or "missing". */
    cache: string;
}

const valueIn = (output: string, name: string): string => {
    const match = new RegExp(`^${name}=(.*)$`, 'm').exec(output);
    if (match === null) {
        throw new Error(`No ${name} in the result of a Groovy fixture: ${output}`);
    }

    return match[1];
};

const userOn = (node: JahiaNode, user: string): Cypress.Chainable<UserOnNode> =>
    groovyOn(node, 'groovy/userOnNode.groovy', {USER_NAME: user}).then(output => ({
        jcr: valueIn(output, 'JCR'),
        cache: valueIn(output, 'CACHE')
    }));

/**
 * Waits until every node finds the user in its own JCR. A new user reaches the JCR of the other node
 * a few seconds after its creation. Until then, a lookup of the user on that node caches "no such
 * user" for 600 seconds, and Jahia copies this entry to the other nodes. The node that created the
 * user can keep it: the user is then unknown there, and each session of the user is guest. So no
 * request may name a new user before this wait ends, and the wait never looks the user up through
 * the cache.
 */
export const waitForUserOnEveryNode = (user: string, patienceMs: number = REPLICATION_PATIENCE_MS): void => {
    [PROCESSING, BROWSING].forEach(node => {
        let deadline = 0;
        const attempt = (): void => {
            userOn(node, user).then(known => {
                if (known.jcr !== 'none' && known.cache !== 'missing') {
                    return;
                }

                if (Date.now() > deadline) {
                    throw new Error(
                        `The ${node.label} does not know the user ${user}: JCR ${known.jcr}, cache ${known.cache}`
                    );
                }

                // The JCR of a node has no event that Cypress could wait for: the spec asks again a bit later.
                // eslint-disable-next-line cypress/no-unnecessary-waiting
                cy.wait(POLL_MS, {log: false});
                attempt();
            });
        };

        // The patience starts when Cypress runs the wait, after the creation of the user.
        cy.then(() => {
            deadline = Date.now() + patienceMs;
            attempt();
        });
    });
};

/**
 * Waits until every node gives the user the permission on the root node, in a JCR session of the user:
 * the check that the module makes for the settings page. A role and its grant are written on the node
 * that the call reaches, and they reach the other node through the journal of the JCR a few seconds
 * after the call returns. Until then, that node refuses the user. The wait reads the roles and the
 * grants again at each try (groovy/permissionOnNode.groovy opens a new session) and caches nothing.
 */
export const waitForPermissionOnEveryNode = (
    user: string,
    permission: string,
    patienceMs: number = REPLICATION_PATIENCE_MS
): void => {
    [PROCESSING, BROWSING].forEach(node => {
        let deadline = 0;
        const attempt = (): void => {
            groovyOn(node, 'groovy/permissionOnNode.groovy', {USER_NAME: user, PERMISSION_NAME: permission}).then(
                output => {
                    const granted = valueIn(output, 'PERMISSION') === 'true';
                    if (granted) {
                        return;
                    }

                    if (Date.now() > deadline) {
                        throw new Error(
                            `The ${node.label} does not give the user ${user} the permission ${permission} ` +
                                `in ${patienceMs} ms: ${output.replace(/\n/g, ' ')}`
                        );
                    }

                    // The JCR of a node has no event that Cypress could wait for: the spec asks again a bit later.
                    // eslint-disable-next-line cypress/no-unnecessary-waiting
                    cy.wait(POLL_MS, {log: false});
                    attempt();
                }
            );
        };

        // The patience starts when Cypress runs the wait, after the grant.
        cy.then(() => {
            deadline = Date.now() + patienceMs;
            attempt();
        });
    });
};

/** Runs a command of the Karaf console of one node, such as sudo:revoke-all. */
export const karafOn = (node: JahiaNode, command: string): Cypress.Chainable<string> =>
    provisionOn(node, `- karafCommand: "${command}"`);

/** @returns the lines of the log of the node that hold the text */
export const auditOn = (node: JahiaNode, text: string): Cypress.Chainable<string[]> =>
    groovyOn(node, 'groovy/auditLines.groovy', {AUDIT_TEXT: text}).then(output =>
        output
            .split('\n')
            .filter(line => line.startsWith('LINE '))
            .map(line => line.substring('LINE '.length))
    );

/** Checks that the log of the node holds the text, within the time that a message of the cluster takes. */
export const expectAuditOn = (node: JahiaNode, text: string, patienceMs: number = REPLICATION_PATIENCE_MS): void => {
    const deadline = Date.now() + patienceMs;
    const attempt = (): void => {
        auditOn(node, text).then(lines => {
            if (lines.length > 0) {
                return;
            }

            if (Date.now() > deadline) {
                throw new Error(`The log of the ${node.label} holds no line with ${text}`);
            }

            // The log has no event that Cypress could wait for: the spec reads it again a bit later.
            // eslint-disable-next-line cypress/no-unnecessary-waiting
            cy.wait(POLL_MS, {log: false});
            attempt();
        });
    };

    attempt();
};

const QUERY_SETTINGS = `query { sudo { settings {
    enabled durationSeconds maxAttempts attemptWindowSeconds factorMinAgeSeconds
    rules { id users groups target proofs }
    rootLogin allowedIps clientIpHeader clientIpPosition trustContainerAddress notifyOnConfigChange
    warnings { field code message } notificationStatus canSendNotifications fileBacked revision clusterState
} } }`;

interface SettingsBody {
    data?: {sudo?: {settings?: Settings | null} | null} | null;
    errors?: Array<{message: string}>;
}

/** @returns the settings that the module of the node reads, asked as root */
export const settingsOn = (node: JahiaNode): Cypress.Chainable<Settings> => {
    cy.clearAllCookies({log: false});
    return cy
        .request<SettingsBody>({
            method: 'POST',
            url: `${node.url}/modules/graphql`,
            headers: {Origin: node.url},
            body: {query: QUERY_SETTINGS},
            auth: {user: 'root', pass: Cypress.env('SUPER_USER_PASSWORD') as string},
            failOnStatusCode: false
        })
        .then(response => {
            expect(response.status, `HTTP status of the settings of the ${node.label}`).to.eq(200);
            expect(response.body.errors, `errors of the settings of the ${node.label}`).to.eq(undefined);
            return response.body.data.sudo.settings;
        });
};

/** Waits until the module of the node reads settings that pass the check. */
export const waitForSettingsOn = (
    node: JahiaNode,
    check: (settings: Settings) => boolean,
    what: string,
    patienceMs: number = REPLICATION_PATIENCE_MS
): Cypress.Chainable<Settings> => {
    const deadline = Date.now() + patienceMs;
    const attempt = (): Cypress.Chainable<Settings> =>
        settingsOn(node).then(settings => {
            if (check(settings)) {
                return cy.wrap(settings, {log: false});
            }

            if (Date.now() > deadline) {
                throw new Error(`The ${node.label} did not read ${what} in ${patienceMs} ms`);
            }

            // eslint-disable-next-line cypress/no-unnecessary-waiting
            cy.wait(POLL_MS, {log: false});
            return attempt();
        });
    return attempt();
};

/** Replaces the configuration of the module on one node; Cellar brings it to the other node. */
export const configureCluster = (properties: Record<string, string>): void => {
    groovyOn(PROCESSING, 'groovy/configureSudo.groovy', {PROPERTIES_JSON: JSON.stringify(properties)}).then(output =>
        expect(output, 'result of the configuration').to.contain('CONFIGURED=true')
    );
    settingsOn(PROCESSING).then(processing =>
        waitForSettingsOn(BROWSING, browsing => browsing.revision === processing.revision, 'the same settings')
    );
};

/** @returns the values of the file of the configuration in karaf/etc of the node */
export const fileOn = (node: JahiaNode): Cypress.Chainable<Record<string, string>> =>
    groovyOn(node, 'groovy/readSudoFile.groovy').then(output => {
        const values: Record<string, string> = {};
        output.split('\n').forEach(line => {
            const match = /^VALUE\s+([^=:\s]+)\s*[=:]\s*(.*)$/.exec(line);
            if (match) {
                values[match[1]] = match[2].trim();
            }
        });
        return values;
    });

const MUTATION_SAVE = `mutation ($settings: InputSudoSettingsForm!, $revision: String!) {
    sudo { saveSettings(settings: $settings, revision: $revision) { success status revision } }
}`;

/** Saves the settings from the page of the node, as the user of the session; a refusal fails the spec. */
export const saveOn = (node: JahiaNode, session: Session, change: Partial<SettingsInput>): void => {
    settingsOn(node).then(settings => {
        const input = {...toInput(settings), ...change};
        graphqlOn(node, session, MUTATION_SAVE, {settings: input, revision: settings.revision}).then(response => {
            expect(response.status, `HTTP status of the save on the ${node.label}`).to.eq(200);
            expect(response.body.errors, `errors of the save on the ${node.label}`).to.eq(undefined);
            expect(response.body.data.sudo, `result of the save on the ${node.label}`).to.have.nested.property(
                'saveSettings.status',
                'SAVED'
            );
        });
    });
};
