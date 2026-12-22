import {createUser, deleteUser} from '@jahia/cypress';
import {configureSudo, elevate, resetSudo, USER_PASSWORD, whoAmI, withRootHelpers} from './utils/sudo';

// A rule names this user. The user is signed in for the check of the refusal that comes after the one of the guest.
const OPERATOR = 'sudo-e2e-disabled-operator';

const RULES: Record<string, string> = {
    enabled: 'true',
    'rule.operators.users': OPERATOR
};

describe('Sudo for Jahia - a caller with no session, when the module is disabled', () => {
    before(() => {
        resetSudo();
        withRootHelpers(() => {
            deleteUser(OPERATOR);
            createUser(OPERATOR, USER_PASSWORD);
        });
    });

    after(() => {
        cy.clearCookies();
        // The settings of the other specs: enabled, no rule.
        resetSudo();
        withRootHelpers(() => deleteUser(OPERATOR));
    });

    it('gets NOT_SESSION_AUTHENTICATED on an enabled module', () => {
        configureSudo(RULES).then(output => expect(output).to.contain('ENABLED=true'));
        whoAmI().should('eq', 'guest');

        elevate(USER_PASSWORD).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('NOT_SESSION_AUTHENTICATED');
        });
    });

    it('gets the same answer on a disabled module: the module does not tell a guest that it is off', () => {
        configureSudo({...RULES, enabled: 'false'}).then(output => expect(output).to.contain('ENABLED=false'));
        whoAmI().should('eq', 'guest');

        elevate(USER_PASSWORD).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('NOT_SESSION_AUTHENTICATED');
        });

        whoAmI().should('eq', 'guest');
    });

    it('tells a signed-in user that the module is off, which the guest does not learn', () => {
        configureSudo({...RULES, enabled: 'false'}).then(output => expect(output).to.contain('ENABLED=false'));
        cy.login(OPERATOR, USER_PASSWORD);

        elevate(USER_PASSWORD).then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('DISABLED');
        });
    });
});
