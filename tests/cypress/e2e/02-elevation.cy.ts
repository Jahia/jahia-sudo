import {addUserToGroup, createGroup, createUser, deleteGroup, deleteUser} from '@jahia/cypress';
import {
    addNode,
    configureSudo,
    deleteNode,
    dropElevation,
    elevate,
    expectIdentity,
    resetSudo,
    sudoStatus,
    USER_PASSWORD,
    withRootHelpers
} from './utils/sudo';

// A rule names this user.
const OPERATOR = 'sudo-e2e-operator';
// A rule names a group of this user.
const MEMBER = 'sudo-e2e-member';
// No rule names this user.
const OUTSIDER = 'sudo-e2e-outsider';
// A rule gives this account as a target.
const STAND_IN = 'sudo-e2e-stand-in';
// This user gives wrong proofs. The server keeps the count for some minutes, so each run has its own user.
const CLUMSY = `sudo-e2e-clumsy-${Date.now()}`;
const GROUP = 'sudo-e2e-sudoers';
const USERS = [OPERATOR, MEMBER, OUTSIDER, STAND_IN, CLUMSY];

// Only an administrator can add a node there.
const NODE_PARENT = '/sites/systemsite';
const NODE_NAME = 'sudo-e2e-node';

const SHORTEST_DURATION_SECONDS = 30;
const DEFAULT_DURATION_SECONDS = 900;

const RULES: Record<string, string> = {
    enabled: 'true',
    'rule.operators.users': `${OPERATOR}, ${CLUMSY}`,
    'rule.members.groups': GROUP,
    'rule.standin.users': OPERATOR,
    'rule.standin.target': STAND_IN
};

describe('Sudo for Jahia - elevation of a signed-in user', () => {
    before(() => {
        resetSudo();
        withRootHelpers(() => {
            USERS.forEach(user => deleteUser(user));
            deleteGroup(GROUP);
            USERS.forEach(user => createUser(user, USER_PASSWORD));
            createGroup(GROUP);
            addUserToGroup(MEMBER, GROUP);
        });
    });

    beforeEach(() => {
        deleteNode(`${NODE_PARENT}/${NODE_NAME}`);
        configureSudo(RULES).then(output => {
            expect(output).to.contain('RULES=3');
            expect(output).to.contain('WARNINGS=0');
        });
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        deleteNode(`${NODE_PARENT}/${NODE_NAME}`);
        withRootHelpers(() => {
            USERS.forEach(user => deleteUser(user));
            deleteGroup(GROUP);
        });
    });

    it('gives the rights of root to the session of a user who proves their identity', () => {
        cy.login(OPERATOR, USER_PASSWORD);
        addNode(NODE_PARENT, NODE_NAME).then(added => expect(added, 'node added before the elevation').to.eq(false));

        elevate(USER_PASSWORD).then(result => {
            expect(result.error).to.eq(null);
            expect(result.success).to.eq(true);
            expect(result.status.elevated).to.eq(true);
            expect(result.status.realUser).to.eq(OPERATOR);
            expect(result.status.targetUser).to.eq('root');
            expect(result.status.remainingSeconds).to.be.within(1, DEFAULT_DURATION_SECONDS);
        });

        expectIdentity('root');
        sudoStatus().then(status => {
            expect(status.elevated).to.eq(true);
            expect(status.realUser).to.eq(OPERATOR);
        });
        addNode(NODE_PARENT, NODE_NAME).then(added => expect(added, 'node added during the elevation').to.eq(true));
    });

    it('gives the user their own identity back when they end the elevation', () => {
        cy.login(OPERATOR, USER_PASSWORD);
        elevate(USER_PASSWORD);
        expectIdentity('root');

        dropElevation().then(result => {
            expect(result.success).to.eq(true);
            expect(result.status.elevated).to.eq(false);
        });

        expectIdentity(OPERATOR);
        addNode(NODE_PARENT, NODE_NAME).then(added => expect(added, 'node added after the elevation').to.eq(false));
    });

    it('ends the elevation by itself after its duration', () => {
        configureSudo({...RULES, 'elevation.durationSeconds': String(SHORTEST_DURATION_SECONDS)});
        cy.login(OPERATOR, USER_PASSWORD);
        elevate(USER_PASSWORD).then(result => {
            expect(result.success).to.eq(true);
            expect(result.status.remainingSeconds).to.be.within(1, SHORTEST_DURATION_SECONDS);
        });
        expectIdentity('root');

        // The subject of the test is the passage of time: nothing but the clock ends this wait.
        cy.waitUntil(() => sudoStatus().then(status => !status.elevated), {
            timeout: (SHORTEST_DURATION_SECONDS + 15) * 1000,
            interval: 3000,
            errorMsg: 'the elevation did not end after its duration'
        });

        expectIdentity(OPERATOR);
    });

    it('ends every elevation when the configuration changes', () => {
        cy.login(OPERATOR, USER_PASSWORD);
        elevate(USER_PASSWORD);
        expectIdentity('root');

        configureSudo(RULES);

        sudoStatus().then(status => expect(status.elevated).to.eq(false));
        expectIdentity(OPERATOR);
    });

    it('starts another session of the same user without elevation', () => {
        cy.login(OPERATOR, USER_PASSWORD);
        elevate(USER_PASSWORD);
        expectIdentity('root');

        cy.clearCookies();
        cy.login(OPERATOR, USER_PASSWORD);

        sudoStatus().then(status => expect(status.elevated).to.eq(false));
        expectIdentity(OPERATOR);
    });

    it('lets a member of a group that a rule names elevate', () => {
        cy.login(MEMBER, USER_PASSWORD);

        elevate(USER_PASSWORD).then(result => {
            expect(result.error).to.eq(null);
            expect(result.status.realUser).to.eq(MEMBER);
            expect(result.status.targetUser).to.eq('root');
        });

        expectIdentity('root');
    });

    it('acts as another account than root when a rule gives that target', () => {
        cy.login(OPERATOR, USER_PASSWORD);

        elevate(USER_PASSWORD, {target: STAND_IN}).then(result => {
            expect(result.error).to.eq(null);
            expect(result.status.targetUser).to.eq(STAND_IN);
        });

        expectIdentity(STAND_IN);
        addNode(NODE_PARENT, NODE_NAME).then(added => expect(added, 'node added as the other account').to.eq(false));
    });

    it('refuses a target that no rule gives to the user', () => {
        cy.login(MEMBER, USER_PASSWORD);

        elevate(USER_PASSWORD, {target: STAND_IN}).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('NOT_ALLOWED');
        });

        expectIdentity(MEMBER);
    });

    it('refuses a user that no rule names, even with the right password', () => {
        cy.login(OUTSIDER, USER_PASSWORD);

        elevate(USER_PASSWORD).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('NOT_ALLOWED');
            expect(result.status.elevated).to.eq(false);
        });

        expectIdentity(OUTSIDER);
    });

    it('refuses a wrong password, and the user stays themselves', () => {
        cy.login(OPERATOR, USER_PASSWORD);

        elevate('not-the-password').then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('PROOF_FAILED');
            expect(result.status.elevated).to.eq(false);
        });

        expectIdentity(OPERATOR);
    });

    it('refuses the password of the target: the proof is about the user that is signed in', () => {
        // Another user than in the test before: the server counts the wrong proofs of each user
        // for some minutes, and refuses a user after the third one.
        cy.login(MEMBER, USER_PASSWORD);

        elevate(Cypress.env('SUPER_USER_PASSWORD')).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('PROOF_FAILED');
        });

        expectIdentity(MEMBER);
    });

    it('refuses the right password after too many wrong ones, and leaves the account usable', () => {
        configureSudo({...RULES, 'elevation.maxAttempts': '2'});
        cy.login(CLUMSY, USER_PASSWORD);
        elevate('wrong-1').then(result => expect(result.error).to.eq('PROOF_FAILED'));
        elevate('wrong-2').then(result => expect(result.error).to.eq('PROOF_FAILED'));

        elevate(USER_PASSWORD).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('THROTTLED');
        });

        expectIdentity(CLUMSY);
        cy.clearCookies();
        cy.login(CLUMSY, USER_PASSWORD);
        expectIdentity(CLUMSY);
    });

    it('refuses a request that signs in with a Basic header: an elevation needs a session', () => {
        const auth = {user: OPERATOR, pass: USER_PASSWORD};

        elevate(USER_PASSWORD, {auth}).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('NOT_SESSION_AUTHENTICATED');
        });

        expectIdentity(OPERATOR, {auth});
    });

    it('refuses root, which has nothing to gain', () => {
        cy.login();

        elevate(Cypress.env('SUPER_USER_PASSWORD')).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('ALREADY_ROOT');
        });
    });

    it('refuses everybody when the feature is off', () => {
        configureSudo({...RULES, enabled: 'false'}).then(output => expect(output).to.contain('ENABLED=false'));
        cy.login(OPERATOR, USER_PASSWORD);

        elevate(USER_PASSWORD).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('DISABLED');
        });

        expectIdentity(OPERATOR);
    });
});
