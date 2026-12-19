/**
 * Helpers of the sudo specs.
 *
 * An elevation lives in the HTTP session of the user, so the specs sign in through the login
 * form and send their GraphQL requests with the cookie of that session. The Apollo client of
 * `@jahia/cypress` sends a Basic header with each request and has no session: the module
 * refuses to elevate such a request.
 */

export type Headers = Record<string, string>;

export interface Credentials {
    user: string;
    pass: string;
}

/** What makes a request differ from a plain request of the browser. */
export interface Sender {
    /** Headers to add, for example the one that gives the address of the client. */
    headers?: Headers;
    /** Credentials for a Basic header. Without them, the request only has the cookies. */
    auth?: Credentials;
}

export interface SudoStatus {
    elevated: boolean;
    realUser: string | null;
    targetUser: string | null;
    remainingSeconds: number;
}

export interface SudoResult {
    success: boolean;
    error: string | null;
    status: SudoStatus;
}

/** The part of a GraphQL answer that the specs read. */
export interface GraphqlBody {
    data?: {
        currentUser?: {name?: string} | null;
        sudo?: {status?: SudoStatus; elevate?: SudoResult; drop?: SudoResult; targets?: unknown[]} | null;
        jcr?: {mutateNode?: {addChild?: {uuid?: string} | null} | null} | null;
        admin?: {jahia?: {configuration?: {value?: string | null} | null} | null} | null;
        __type?: {fields?: Array<{name: string}>} | null;
    } | null;
    errors?: Array<{message: string; errorType?: string}>;
}

/** The password that the specs give to the users that they create. */
export const USER_PASSWORD = 'SudoE2e-Passw0rd';

/** An address that no allow-list of the specs holds. It belongs to a documentation range. */
export const ADDRESS_OUTSIDE = '203.0.113.9';
/** An address that the allow-list of the specs holds, and that no machine of the stack has. */
export const ADDRESS_INSIDE = '198.51.100.7';
/** The header in which the specs give the address of the client, as a reverse proxy does. */
export const CLIENT_ADDRESS_HEADER = 'X-Sudo-E2E-Client';
/**
 * What a request sends to come from the address of the allow-list of the specs.
 *
 * The object is frozen, and each request gets a copy of it. `cy.request` writes the content
 * type of the body into the headers object that it receives: a shared object would carry the
 * content type of one request into the next ones.
 */
export const FROM_INSIDE: Readonly<Headers> = Object.freeze({[CLIENT_ADDRESS_HEADER]: ADDRESS_INSIDE});
/** The header in which Tomcat reads the address of a client, when the peer is a proxy for it. */
export const HEADER_OF_TOMCAT = 'X-Forwarded-For';
/**
 * What the helpers that configure the module send, so they keep their access when a spec
 * refuses root. The first header counts when the module reads the header of the specs. The
 * second one counts when the module accepts the address that Tomcat gives.
 */
const FROM_INSIDE_FOR_HELPERS: Readonly<Headers> = Object.freeze({...FROM_INSIDE, [HEADER_OF_TOMCAT]: ADDRESS_INSIDE});
const SUDO_PID = 'org.jahia.community.sudo';

const STATUS_FIELDS = 'elevated realUser targetUser remainingSeconds';
export const QUERY_STATUS = `query { sudo { status { ${STATUS_FIELDS} } } }`;
const MUTATION_ELEVATE = `mutation ($value: String!, $proof: String, $target: String) {
    sudo { elevate(value: $value, proof: $proof, target: $target) { success error status { ${STATUS_FIELDS} } } }
}`;
const MUTATION_DROP = `mutation { sudo { drop { success error status { ${STATUS_FIELDS} } } } }`;
const QUERY_CURRENT_USER = 'query { currentUser { name } }';
const MUTATION_ADD_NODE = `mutation ($parent: String!, $name: String!) {
    jcr { mutateNode(pathOrId: $parent) { addChild(name: $name, primaryNodeType: "jnt:contentList") { uuid } } }
}`;
const MUTATION_SET_PROPERTY = `mutation ($pid: String!, $name: String!, $value: String!) {
    admin { jahia { configuration(pid: $pid) { value(name: $name, value: $value) } } }
}`;

/**
 * Sends a GraphQL request with the cookies of the browser, as a page of Jahia does. The Origin
 * header is the one of Jahia: Jahia grants its GraphQL API to its own pages.
 */
export const graphql = (
    query: string,
    variables: Record<string, unknown> = {},
    sender: Sender = {}
): Cypress.Chainable<Cypress.Response<GraphqlBody>> =>
    cy.request({
        method: 'POST',
        url: '/modules/graphql',
        headers: {Origin: Cypress.config().baseUrl, ...sender.headers},
        body: {query, variables},
        failOnStatusCode: false,
        ...(sender.auth ? {auth: sender.auth} : {})
    });

/**
 * Asks Jahia which user the request runs as. The test stack lets each request read this name.
 * A request that Jahia does not answer fails the spec: it is never read as "nobody".
 *
 * @returns the name of the user that Jahia sees for this request
 */
export const whoAmI = (sender: Sender = {}): Cypress.Chainable<string> =>
    graphql(QUERY_CURRENT_USER, {}, sender).then(response => {
        expect(response.status, 'HTTP status of the identity query').to.eq(200);
        expect(response.body.errors, 'errors of the identity query').to.eq(undefined);
        return response.body.data.currentUser.name;
    });

/** Checks who Jahia sees for a request. It checks once: a request is not sent again. */
export const expectIdentity = (expected: string, sender: Sender = {}): void => {
    whoAmI(sender).then(name => expect(name, 'user that Jahia sees').to.eq(expected));
};

/**
 * Tries to add a node, which needs the right to write under the parent.
 *
 * Only a refusal of Jahia counts as "not added". A request that fails for another reason fails
 * the spec: it is never read as a refusal.
 *
 * @returns true if Jahia added the node, false if Jahia refused
 */
export const addNode = (parentPath: string, name: string): Cypress.Chainable<boolean> =>
    graphql(MUTATION_ADD_NODE, {parent: parentPath, name}).then(response => {
        expect(response.status, 'HTTP status of the mutation').to.eq(200);
        if (response.body.data?.jcr?.mutateNode?.addChild?.uuid) {
            return true;
        }

        const reasons = (response.body.errors ?? []).map(error => `${error.errorType ?? ''} ${error.message}`);
        expect(reasons.join(' | '), 'reason why Jahia did not add the node').to.match(/denied/i);
        return false;
    });

export const sudoStatus = (sender: Sender = {}): Cypress.Chainable<SudoStatus> =>
    graphql(QUERY_STATUS, {}, sender).then(response => {
        expect(response.status, 'HTTP status of the status query').to.eq(200);
        expect(response.body.errors, 'errors of the status query').to.eq(undefined);
        return response.body.data.sudo.status;
    });

export const elevate = (
    value: string,
    options: Sender & {proof?: string; target?: string} = {}
): Cypress.Chainable<SudoResult> =>
    graphql(MUTATION_ELEVATE, {value, proof: options.proof, target: options.target}, options).then(response => {
        expect(response.status, 'HTTP status of the elevation').to.eq(200);
        expect(response.body.errors, 'errors of the elevation').to.eq(undefined);
        return response.body.data.sudo.elevate;
    });

export const dropElevation = (sender: Sender = {}): Cypress.Chainable<SudoResult> =>
    graphql(MUTATION_DROP, {}, sender).then(response => {
        expect(response.status, 'HTTP status of the end of the elevation').to.eq(200);
        expect(response.body.errors, 'errors of the end of the elevation').to.eq(undefined);
        return response.body.data.sudo.drop;
    });

/** A page of the system tools. Jahia opens it only to a user with the permission systemToolsAccess. */
export const SYSTEM_TOOLS_PAGE = '/modules/tools/index.jsp';

/** Opens the page of the system tools, and does not follow a redirection: the caller reads it. */
export const openSystemTools = (sender: Sender = {}): Cypress.Chainable<Cypress.Response<unknown>> =>
    cy.request({
        method: 'GET',
        url: SYSTEM_TOOLS_PAGE,
        headers: {...sender.headers},
        followRedirect: false,
        failOnStatusCode: false,
        ...(sender.auth ? {auth: sender.auth} : {})
    });

/** Checks that Jahia shows the page of the system tools to the request. */
export const expectSystemToolsOpen = (sender: Sender = {}): void => {
    openSystemTools(sender).then(response => {
        expect(response.status, 'HTTP status of the system tools').to.eq(200);
    });
};

/**
 * Checks that Jahia refuses the page of the system tools to the request. Jahia refuses with a
 * redirection: to the login page when it knows no user, and to the page "unauthorized" when the
 * user lacks the permission.
 */
export const expectSystemToolsClosed = (sender: Sender = {}): void => {
    openSystemTools(sender).then(response => {
        expect(response.status, 'HTTP status of the system tools').to.eq(302);
        expect(String(response.headers.location), 'redirection of the refusal').to.match(/\/cms\/(login|unauthorized)/);
    });
};

/** Posts the login form. It does not fail on a refusal: the caller checks who is signed in. */
export const signIn = (
    username: string,
    password: string,
    headers: Headers = {}
): Cypress.Chainable<Cypress.Response<unknown>> =>
    cy.request({
        method: 'POST',
        url: '/cms/login',
        form: true,
        body: {username, password},
        headers: {...headers},
        followRedirect: false,
        failOnStatusCode: false
    });

/**
 * Changes one property of the configuration of the module through the GraphQL API of Jahia,
 * as the user of the session. Only an administrator can do it: a user does it during an
 * elevation to root, when root itself cannot sign in.
 */
export const setSudoProperty = (name: string, value: string): void => {
    graphql(MUTATION_SET_PROPERTY, {pid: SUDO_PID, name, value}).then(response => {
        expect(response.status, `HTTP status of the change of ${name}`).to.eq(200);
        expect(response.body.errors, `errors of the change of ${name}`).to.eq(undefined);
        expect(response.body.data.admin.jahia.configuration.value, `new value of ${name}`).to.eq(value);
    });
};

/**
 * Runs a helper that acts as root, without the session of the user of the spec. Such a helper
 * sends a Basic header for root; a session cookie in the same request would make two users
 * claim one request. The session of the user comes back afterwards.
 */
const asRoot = (action: () => void): void => {
    cy.getCookies().then(cookies => {
        cy.clearCookies();
        action();
        // The request of root can leave a session cookie of its own.
        cy.clearCookies();
        cy.then(() => {
            cookies.forEach(cookie => {
                cy.setCookie(cookie.name, cookie.value, {
                    domain: cookie.domain,
                    path: cookie.path,
                    httpOnly: cookie.httpOnly,
                    secure: cookie.secure
                });
            });
        });
    });
};

/**
 * Runs helpers of `@jahia/cypress` that act as root, such as createUser. They send no address,
 * so call this only while the module lets root sign in from everywhere.
 */
export const withRootHelpers = (action: () => void): void => asRoot(action);

const resultOf = (response: unknown): string => {
    const first = Array.isArray(response) ? response[0] : response;
    return typeof first === 'string' ? first : JSON.stringify(first);
};

/** Runs a Groovy fixture as root. The request says that it comes from the allowed address. */
export const runGroovy = (scriptFile: string, replacements: Record<string, string>): Cypress.Chainable<string> => {
    let output = '';
    asRoot(() => {
        cy.runProvisioningScript({
            script: {fileContent: `- executeScript: "${scriptFile}"`, type: 'application/yaml'},
            files: [{fileName: scriptFile, replacements, type: 'text/plain', encoding: 'utf-8'}],
            requestOptions: {headers: {...FROM_INSIDE_FOR_HELPERS}}
        }).then((response: unknown) => {
            output = resultOf(response);
            expect(output, `result of ${scriptFile}`).not.to.contain('SCRIPT_ERROR');
        });
    });
    return cy.then(() => output);
};

/**
 * Replaces the whole configuration of the module and waits until the module read it.
 *
 * @returns what the Groovy script reports, one KEY=value by line
 */
export const configureSudo = (properties: Record<string, string>): Cypress.Chainable<string> =>
    runGroovy('groovy/configureSudo.groovy', {PROPERTIES_JSON: JSON.stringify(properties)}).then(output => {
        expect(output, 'result of the configuration').to.contain('CONFIGURED=true');
        return output;
    });

/** The configuration that the module has when it is installed: enabled, no rule, root may sign in. */
export const resetSudo = (): Cypress.Chainable<string> => configureSudo({enabled: 'true', rootLogin: 'allow'});

/** @returns the state of the bundle and of its service, one KEY=value by line */
export const sudoState = (): Cypress.Chainable<string> => runGroovy('groovy/sudoState.groovy', {});

/** Removes a node if it is there. A script that did not run fails the spec. */
export const deleteNode = (path: string): Cypress.Chainable<string> =>
    runGroovy('groovy/deleteNode.groovy', {NODE_PATH: path}).then(output => {
        expect(output, 'result of the removal').to.match(/REMOVED=(true|false)/);
        return output;
    });

/** The subprotocol that the GraphQL WebSocket endpoint of Jahia speaks (the Apollo one). */
const WEBSOCKET_PROTOCOL = 'graphql-ws';
const WEBSOCKET_PATH = '/modules/graphqlws';
const WEBSOCKET_PATIENCE_MS = 10000;
/** A page of Jahia that opens no WebSocket of its own: the sockets of the specs start from its window. */
const PAGE_OF_THE_SOCKETS = '/cms/login';

/**
 * Loads a page of Jahia, so that the window of the browser belongs to the origin of Jahia and
 * its WebSocket sends the cookies of the session. Call it before the sign-in: a page that Jahia
 * shows to a signed-in user opens sockets of its own.
 */
export const loadPageForSockets = (): void => {
    cy.visit(PAGE_OF_THE_SOCKETS);
};

/** What the server did with a socket: it accepted it (`socket`), or it closed it with `closeCode`. */
export interface SocketOutcome {
    socket: WebSocket | null;
    closeCode: number | null;
}

/**
 * Opens the GraphQL WebSocket of Jahia from the browser, as a page does, and waits until the
 * server accepted the connection ("connection_ack") or closed it.
 *
 * @param marker tells this socket apart for the server: it is the query string of the URL
 * @returns the open socket, if any. The caller closes it with {@link closeSocket}.
 */
export const tryGraphqlSocket = (marker: string): Cypress.Chainable<SocketOutcome> =>
    cy.window({log: false}).then(
        win =>
            new Cypress.Promise<SocketOutcome>((resolve, reject) => {
                const scheme = win.location.protocol === 'https:' ? 'wss' : 'ws';
                const socket = new win.WebSocket(
                    `${scheme}://${win.location.host}${WEBSOCKET_PATH}?${marker}`,
                    WEBSOCKET_PROTOCOL
                );
                const timer = win.setTimeout(
                    () => reject(new Error(`The server did not answer for the WebSocket ${marker}`)),
                    WEBSOCKET_PATIENCE_MS
                );
                socket.onopen = () => socket.send(JSON.stringify({type: 'connection_init', payload: {}}));
                socket.onerror = () => reject(new Error(`The WebSocket ${marker} failed`));
                socket.onclose = event => {
                    win.clearTimeout(timer);
                    resolve({socket: null, closeCode: event.code});
                };

                socket.onmessage = message => {
                    if (JSON.parse(String(message.data)).type === 'connection_ack') {
                        win.clearTimeout(timer);
                        socket.onclose = null;
                        socket.onerror = null;
                        resolve({socket, closeCode: null});
                    }
                };
            })
    );

/**
 * Like {@link tryGraphqlSocket}, for a user whom the server must accept: a refusal fails the spec.
 *
 * @returns the open socket. The caller closes it with {@link closeSocket}.
 */
export const openGraphqlSocket = (marker: string): Cypress.Chainable<WebSocket> =>
    tryGraphqlSocket(marker).then(outcome => {
        if (outcome.socket === null) {
            throw new Error(`The server closed the WebSocket ${marker}: ${outcome.closeCode}`);
        }

        return outcome.socket;
    });

/** Closes a socket of {@link openGraphqlSocket}. */
export const closeSocket = (socket: WebSocket): void => {
    socket.close();
};

/**
 * Reads, from the server, which Jahia user each open WebSocket holds. The GraphQL endpoint of
 * Jahia copies the user into the socket when it opens and keeps it for the life of the socket.
 *
 * @returns the user of each socket, by the marker that the spec gave to its URL
 */
export const webSocketUsers = (): Cypress.Chainable<Record<string, string>> =>
    runGroovy('groovy/webSocketUsers.groovy', {}).then(output => {
        const users: Record<string, string> = {};
        output.split('\n').forEach(line => {
            const match = /^SOCKET query=(.*) user=(\S+)$/.exec(line);
            if (match) {
                users[match[1]] = match[2];
            }
        });
        expect(output, 'result of the list of sockets').to.match(/SOCKETS=\d+/);
        return users;
    });
