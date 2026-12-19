import {createUser, deleteUser} from '@jahia/cypress';
import {
    configureSudo,
    dropElevation,
    elevate,
    expectIdentity,
    resetSudo,
    sudoStatus,
    USER_PASSWORD,
    withRootHelpers
} from './utils/sudo';
import {auditLines} from './utils/settings';

/**
 * The module keeps the grants of a user across a restart, by the JCR path of the user. Each run
 * has its own users, so that a run never meets the budget that an earlier run used.
 */
const RUN = Date.now();
/** This user elevates and ends again and again. */
const LOOPER = `sudo-e2e-looper-${RUN}`;
/** This user keeps one elevation while the other user loops. */
const KEEPER = `sudo-e2e-keeper-${RUN}`;
/** This user elevates a few times, as an administrator does. */
const STEADY = `sudo-e2e-steady-${RUN}`;
const USERS = [LOOPER, KEEPER, STEADY];
/** The grants of one user in the window of the budget. */
const MAX_GRANTS = 10;
const STEADY_ELEVATIONS = 3;

const RULES: Record<string, string> = {
    enabled: 'true',
    'rule.operators.users': USERS.join(', ')
};

/** Elevates and ends the elevation, and checks that both worked. */
const elevateAndEnd = (round: number): void => {
    elevate(USER_PASSWORD).then(result => {
        expect(result.error, `error of the elevation ${round}`).to.eq(null);
        expect(result.success, `elevation ${round}`).to.eq(true);
    });
    dropElevation().then(result => expect(result.success, `end of the elevation ${round}`).to.eq(true));
};

describe('Sudo for Jahia - the budget of grants of a user', () => {
    before(() => {
        resetSudo();
        withRootHelpers(() => USERS.forEach(user => createUser(user, USER_PASSWORD)));
        configureSudo(RULES).then(output => expect(output).to.contain('RULES=1'));
    });

    after(() => {
        cy.clearCookies();
        resetSudo();
        withRootHelpers(() => USERS.forEach(user => deleteUser(user)));
    });

    it('never refuses a few elevations of an administrator', () => {
        cy.clearCookies();
        cy.login(STEADY, USER_PASSWORD);
        for (let round = 1; round <= STEADY_ELEVATIONS; round++) {
            elevateAndEnd(round);
        }

        expectIdentity(STEADY);
    });

    it('refuses the loop of one user at its budget, and keeps the elevation of another user', () => {
        cy.clearCookies();
        cy.login(KEEPER, USER_PASSWORD);
        elevate(USER_PASSWORD).then(result => expect(result.success, 'elevation of the other user').to.eq(true));
        cy.getCookies().as('keeperCookies');

        cy.clearCookies();
        cy.login(LOOPER, USER_PASSWORD);
        for (let round = 1; round <= MAX_GRANTS; round++) {
            elevateAndEnd(round);
        }

        elevate(USER_PASSWORD).then(result => {
            expect(result.success, 'elevation beyond the budget').to.eq(false);
            expect(result.error, 'error beyond the budget').to.eq('ELEVATION_LIMIT');
            expect(result.status.elevated).to.eq(false);
        });
        expectIdentity(LOOPER);
        auditLines(`REFUSED reason=ELEVATION_LIMIT user=${LOOPER} `).then(lines =>
            expect(lines.count, 'audit lines of the refusal').to.eq(1)
        );

        cy.clearCookies();
        cy.get<Cypress.Cookie[]>('@keeperCookies').then(cookies =>
            cookies.forEach(cookie =>
                cy.setCookie(cookie.name, cookie.value, {
                    domain: cookie.domain,
                    path: cookie.path,
                    httpOnly: cookie.httpOnly
                })
            )
        );
        sudoStatus().then(status => {
            expect(status.elevated, 'elevation of the other user after the loop').to.eq(true);
            expect(status.realUser).to.eq(KEEPER);
        });
        expectIdentity('root');
    });
});
