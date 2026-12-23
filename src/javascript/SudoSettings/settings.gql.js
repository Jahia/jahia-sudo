import gql from 'graphql-tag';

/** Every key of the configuration, its warnings and the state of the notifications. */
export const SettingsQuery = gql`
    query JahiaSudoSettings {
        sudo {
            settings {
                enabled
                durationSeconds
                maxAttempts
                attemptWindowSeconds
                factorMinAgeSeconds
                rules {
                    id
                    users
                    groups
                    target
                    proofs
                }
                rootLogin
                allowedIps
                clientIpHeader
                clientIpPosition
                trustContainerAddress
                notifyOnConfigChange
                warnings {
                    field
                    code
                    message
                    advisory
                }
                emptyKeys
                clusterState
                rootLoginWhileUnavailable
                notificationStatus
                canSendNotifications
                fileBacked
                revision
            }
        }
    }
`;

/** Saves every key. The revision is the one that the page read: a change made meanwhile is a conflict. */
export const SaveSettingsMutation = gql`
    mutation JahiaSudoSaveSettings($settings: InputSudoSettingsForm!, $revision: String!,
        $confirmRootLoginDeny: Boolean, $confirmNoRule: Boolean, $confirmClientAddress: Boolean, $removeKeys: [String]) {
        sudo {
            saveSettings(settings: $settings, revision: $revision, confirmRootLoginDeny: $confirmRootLoginDeny,
                confirmNoRule: $confirmNoRule, confirmClientAddress: $confirmClientAddress, removeKeys: $removeKeys) {
                success
                status
                revision
                fieldErrors {
                    field
                    code
                    message
                }
                confirmations
                warnings {
                    field
                    code
                    message
                }
            }
        }
    }
`;
