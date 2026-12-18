import gql from 'graphql-tag';

/**
 * What the entry needs to know: the elevation of the session, and what the rules give to the
 * real user. Both answers are about the user that signed in, also during an elevation.
 */
export const SudoStateQuery = gql`
    query JahiaSudoState {
        sudo {
            status {
                elevated
                realUser
                targetUser
                remainingSeconds
            }
            targets {
                name
                durationSeconds
                proofs {
                    type
                    available
                }
            }
        }
    }
`;

/** The proof travels as a variable only: a server can record the text of a query. */
export const ElevateMutation = gql`
    mutation JahiaSudoElevate($value: String!, $proof: String, $target: String) {
        sudo {
            elevate(value: $value, proof: $proof, target: $target) {
                success
                error
            }
        }
    }
`;

export const DropMutation = gql`
    mutation JahiaSudoDrop {
        sudo {
            drop {
                success
                error
            }
        }
    }
`;
