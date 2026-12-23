/** The settings that the server gives in the tests of the page. */
export const SETTINGS = Object.freeze({
    enabled: true,
    durationSeconds: 900,
    maxAttempts: 3,
    attemptWindowSeconds: 600,
    factorMinAgeSeconds: 86400,
    rules: [{id: 'admins', users: ['alice', 'bob'], groups: ['sudoers'], target: 'root', proofs: ['password', 'totp']}],
    rootLogin: 'allow',
    allowedIps: ['127.0.0.1', '::1'],
    clientIpHeader: '',
    clientIpPosition: '',
    trustContainerAddress: false,
    notifyOnConfigChange: true
});

/** The answer of the query, with the fields that only the server knows. */
export const settingsAnswer = (overrides = {}) => ({
    data: {
        sudo: {
            settings: {
                ...SETTINGS,
                warnings: [],
                emptyKeys: [],
                clusterState: 'SINGLE_SERVER',
                rootLoginWhileUnavailable: 'allowed',
                notificationStatus: 'READY',
                canSendNotifications: true,
                fileBacked: true,
                revision: 'rev-1',
                ...overrides
            }
        }
    }
});
