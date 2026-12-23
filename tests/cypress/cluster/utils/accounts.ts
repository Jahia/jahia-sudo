/**
 * The accounts of the cluster specs. None of them is root or a member of the group
 * administrators: a rule of the module names the operator, and a server role gives the editor
 * the permission of the page of the settings.
 */
import {grantRoles} from '@jahia/cypress';
import {runGroovy, USER_PASSWORD, withRootHelpers} from '../../e2e/utils/sudo';
import {serverRole, SETTINGS_PERMISSION} from '../../e2e/utils/settings';
import {waitForPermissionOnEveryNode, waitForUserOnEveryNode} from './cluster';

/** A rule names this user: it may elevate to root. */
export const OPERATOR = 'sudo-cluster-operator';
/** A server role gives this user the permission of the page of the settings, and nothing else. */
export const EDITOR = 'sudo-cluster-editor';
const EDITOR_ROLE = 'sudo-cluster-settings-editor';

export const PASSWORD = USER_PASSWORD;

/** The settings of the cluster specs: one rule for the operator, root may sign in for the helpers. */
export const RULES: Record<string, string> = {
    enabled: 'true',
    rootLogin: 'allow',
    'notification.configChange': 'true',
    'rule.operators.users': OPERATOR
};

/**
 * Creates the accounts that do not exist yet, on the processing node. The phases of the cluster run
 * share them. It returns once both nodes know every account (see waitForUserOnEveryNode) and give the
 * editor the permission of the settings page (see waitForPermissionOnEveryNode).
 */
export const createAccounts = (users: string[] = []): void => {
    const accounts = [OPERATOR, EDITOR, ...users];
    accounts.forEach(user =>
        runGroovy('groovy/ensureUser.groovy', {USER_NAME: user, USER_SECRET: PASSWORD}).then(output =>
            expect(output, `account ${user}`).to.contain('EXISTS=true')
        )
    );
    // The wait comes before the role: the browsing node may look up the user that the role names.
    accounts.forEach(user => waitForUserOnEveryNode(user));
    serverRole('create', EDITOR_ROLE, [SETTINGS_PERMISSION, 'administrationAccess']);
    withRootHelpers(() => grantRoles('/', [EDITOR_ROLE], EDITOR, 'USER'));
    // The role and its grant reach the other node after the calls above return.
    waitForPermissionOnEveryNode(EDITOR, SETTINGS_PERMISSION);
};
