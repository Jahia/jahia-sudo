/**
 * Helpers of the specs of the page of the settings: its GraphQL API, the file of the
 * configuration in karaf/etc, the audit log, and a role that holds the permission of the page.
 */
import {graphql, runGroovy, Sender} from './sudo';

export interface Rule {
    id: string;
    users: string[];
    groups: string[];
    target: string;
    proofs: string[];
}

/** Every key of the configuration, as the API gives it and as a save takes it. */
export interface SettingsInput {
    enabled: boolean;
    durationSeconds: number;
    maxAttempts: number;
    attemptWindowSeconds: number;
    factorMinAgeSeconds: number;
    rules: Rule[];
    rootLogin: string;
    allowedIps: string[];
    clientIpHeader: string;
    clientIpPosition: string;
    trustContainerAddress: boolean;
    notifyOnConfigChange: boolean;
}

export interface Issue {
    field: string;
    code: string;
    message: string;
}

export interface Settings extends SettingsInput {
    warnings: Issue[];
    notificationStatus: string;
    canSendNotifications: boolean;
    fileBacked: boolean;
    revision: string;
    /** Whether this node hears the other nodes of a cluster. Only the cluster specs ask for it. */
    clusterState?: string;
}

export interface SaveResult {
    success: boolean;
    status: string;
    revision: string;
    fieldErrors: Issue[];
    confirmations: string[];
    warnings: Issue[];
}

interface SettingsBody {
    data?: {sudo?: {settings?: Settings | null; saveSettings?: SaveResult | null} | null} | null;
    errors?: Array<{message: string}>;
}

/** The permission of the page; the module declares it at the top of the tree of permissions. */
export const SETTINGS_PERMISSION = 'adminSudo';
/** The path of the page in the server administration. */
export const SETTINGS_PAGE = '/jahia/administration/jahia-sudo-settings';

const INPUT_KEYS: Array<keyof SettingsInput> = [
    'enabled',
    'durationSeconds',
    'maxAttempts',
    'attemptWindowSeconds',
    'factorMinAgeSeconds',
    'rules',
    'rootLogin',
    'allowedIps',
    'clientIpHeader',
    'clientIpPosition',
    'trustContainerAddress',
    'notifyOnConfigChange'
];

const QUERY_SETTINGS = `query JahiaSudoSettings { sudo { settings {
    enabled durationSeconds maxAttempts attemptWindowSeconds factorMinAgeSeconds
    rules { id users groups target proofs }
    rootLogin allowedIps clientIpHeader clientIpPosition trustContainerAddress notifyOnConfigChange
    warnings { field code message } notificationStatus canSendNotifications fileBacked revision
} } }`;
const MUTATION_SAVE = `mutation JahiaSudoSaveSettings($settings: InputSudoSettingsForm!, $revision: String!,
    $confirmRootLoginDeny: Boolean, $confirmNoRule: Boolean, $confirmClientAddress: Boolean) {
    sudo { saveSettings(settings: $settings, revision: $revision, confirmRootLoginDeny: $confirmRootLoginDeny,
        confirmNoRule: $confirmNoRule, confirmClientAddress: $confirmClientAddress) {
        success status revision fieldErrors { field code message } confirmations warnings { field code message }
    } }
}`;

/** @returns the answer of the query of the settings, refused or not */
export const querySettings = (sender: Sender = {}): Cypress.Chainable<Cypress.Response<SettingsBody>> =>
    graphql(QUERY_SETTINGS, {}, sender) as unknown as Cypress.Chainable<Cypress.Response<SettingsBody>>;

/** @returns the settings; a refusal fails the spec */
export const readSettings = (sender: Sender = {}): Cypress.Chainable<Settings> =>
    querySettings(sender).then(response => {
        expect(response.status, 'HTTP status of the settings query').to.eq(200);
        expect(response.body.errors, 'errors of the settings query').to.eq(undefined);
        return response.body.data.sudo.settings;
    });

/** @returns the keys of the settings that a save takes */
export const toInput = (settings: Settings): SettingsInput =>
    Object.fromEntries(INPUT_KEYS.map(key => [key, settings[key]])) as unknown as SettingsInput;

export interface Confirmations {
    confirmRootLoginDeny?: boolean;
    confirmNoRule?: boolean;
    confirmClientAddress?: boolean;
}

/** @returns the answer of a save, refused or not */
export const postSettings = (
    settings: SettingsInput,
    revision: string,
    confirmations: Confirmations = {},
    sender: Sender = {}
): Cypress.Chainable<Cypress.Response<SettingsBody>> =>
    graphql(MUTATION_SAVE, {settings, revision, ...confirmations}, sender) as unknown as Cypress.Chainable<
        Cypress.Response<SettingsBody>
    >;

/** @returns the result of a save; a refusal of the API fails the spec */
export const saveSettings = (
    settings: SettingsInput,
    revision: string,
    confirmations: Confirmations = {},
    sender: Sender = {}
): Cypress.Chainable<SaveResult> =>
    postSettings(settings, revision, confirmations, sender).then(response => {
        expect(response.status, 'HTTP status of the save').to.eq(200);
        expect(response.body.errors, 'errors of the save').to.eq(undefined);
        return response.body.data.sudo.saveSettings;
    });

/** Checks that the API refuses the request, and that its answer holds no setting. */
export const expectRefused = (response: Cypress.Response<SettingsBody>, what: string): void => {
    expect(response.status, `HTTP status of ${what}`).to.eq(200);
    const messages = (response.body.errors ?? []).map(error => error.message).join(' | ');
    expect(messages, `refusal of ${what}`).to.match(/denied/i);
    const sudo = response.body.data?.sudo;
    expect(sudo?.settings ?? null, `settings in the refusal of ${what}`).to.eq(null);
    expect(sudo?.saveSettings ?? null, `result in the refusal of ${what}`).to.eq(null);
};

export interface SudoFile {
    exists: boolean;
    firstLine: string;
    comments: number;
    values: Record<string, string>;
}

/** @returns the file of the configuration of the module in karaf/etc */
export const readSudoFile = (): Cypress.Chainable<SudoFile> =>
    runGroovy('groovy/readSudoFile.groovy', {}).then(output => {
        const file: SudoFile = {exists: false, firstLine: '', comments: 0, values: {}};
        output.split('\n').forEach(line => {
            if (line.startsWith('EXISTS=')) {
                file.exists = line === 'EXISTS=true';
            } else if (line.startsWith('FIRST_LINE=')) {
                file.firstLine = line.substring('FIRST_LINE='.length);
            } else if (line.startsWith('COMMENTS=')) {
                file.comments = Number(line.substring('COMMENTS='.length));
            } else if (line.startsWith('VALUE ')) {
                const match = /^VALUE\s+([^=:\s]+)\s*[=:]\s*(.*)$/.exec(line);
                if (match) {
                    file.values[match[1]] = match[2].trim();
                }
            }
        });
        return file;
    });

/** Changes one key in the file of the configuration, as an operator would, and waits until the module read it. */
export const editSudoFile = (key: string, value: string): Cypress.Chainable<string> =>
    runGroovy('groovy/editSudoFile.groovy', {KEY_NAME: key, KEY_VALUE: value}).then(output => {
        expect(output, 'result of the edit of the file').to.contain('EDITED=true');
        return output;
    });

/** @returns the lines of the log of Jahia that hold the text, the newest last, and how many there are */
export const auditLines = (text: string): Cypress.Chainable<{count: number; lines: string[]}> =>
    runGroovy('groovy/auditLines.groovy', {AUDIT_TEXT: text}).then(output => {
        const count = Number((/COUNT=(\d+)/.exec(output) ?? ['', '-1'])[1]);
        expect(count, `lines of the log that hold ${text}`).to.be.at.least(0);
        const lines = output
            .split('\n')
            .filter(line => line.startsWith('LINE '))
            .map(line => line.substring('LINE '.length));
        return {count, lines};
    });

/** Creates a server role that holds the permissions, or removes it. */
export const serverRole = (
    action: 'create' | 'remove',
    name: string,
    permissions: string[] = []
): Cypress.Chainable<string> =>
    runGroovy('groovy/sudoEditorRole.groovy', {
        ROLE_ACTION: action,
        ROLE_NAME: name,
        ROLE_PERMISSIONS: permissions.join(',')
    }).then(output => {
        expect(output, `result of the ${action} of the role ${name}`).to.contain(`DONE=${action}`);
        return output;
    });
