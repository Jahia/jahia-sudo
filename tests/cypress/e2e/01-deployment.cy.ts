import {elevate, graphql, QUERY_STATUS, resetSudo, sudoState, sudoStatus, whoAmI} from './utils/sudo';

describe('Sudo for Jahia - the module on a running Jahia', () => {
    before(() => {
        resetSudo();
    });

    it('starts, registers its service and can check a password', () => {
        sudoState().then(state => {
            expect(state).to.contain('BUNDLE=ACTIVE');
            expect(state).to.contain('SERVICE=PRESENT');
            expect(state).to.match(/PROOFS=.*password/);
            expect(state).not.to.contain('SCRIPT_ERROR');
        });
    });

    it('reads a configuration and reports what it cannot use', () => {
        resetSudo().then(output => {
            expect(output).to.contain('ENABLED=true');
            expect(output).to.contain('RULES=0');
            expect(output).to.contain('ROOT_DENIED=false');
            expect(output).to.contain('WARNINGS=0');
        });
    });

    it('puts its GraphQL API under one field of the query and one field of the mutation', () => {
        cy.login();
        const fieldsOf = (type: string) =>
            graphql(`query { __type(name: "${type}") { fields { name } } }`).then(response =>
                (response.body.data?.__type?.fields ?? []).map(field => field.name)
            );

        fieldsOf('SudoQuery').should('have.members', ['status', 'targets', 'settings']);
        fieldsOf('SudoMutation').should('have.members', ['elevate', 'drop', 'saveSettings']);
        fieldsOf('Query').should('include', 'sudo');
        fieldsOf('Mutation').should('include', 'sudo');
    });

    it('tells a signed-in user that no elevation is active', () => {
        cy.login();

        sudoStatus().then(status => {
            expect(status.elevated).to.eq(false);
            expect(status.realUser).to.eq('root');
            expect(status.targetUser).to.eq(null);
        });
    });

    it('opens its GraphQL fields to a page of the same Jahia, also for a visitor who is not privileged', () => {
        // Without the rule that the module ships, Jahia answers "Permission denied" to this visitor.
        sudoStatus().then(status => {
            expect(status.elevated).to.eq(false);
            expect(status.realUser).to.eq(null);
            expect(status.targetUser).to.eq(null);
        });
    });

    it('gives a visitor who is not signed in no identity to elevate', () => {
        whoAmI().should('eq', 'guest');

        elevate('anything').then(result => {
            expect(result.success).to.eq(false);
            expect(result.error).to.eq('NOT_SESSION_AUTHENTICATED');
        });

        whoAmI().should('eq', 'guest');
    });

    it('keeps its GraphQL fields closed for a request that does not come from a page of this Jahia', () => {
        const body = {query: QUERY_STATUS};

        // A script that sends no Origin header: Jahia cannot tell where the request comes from.
        cy.request({method: 'POST', url: '/modules/graphql', body, failOnStatusCode: false}).then(response => {
            expect(response.body?.data?.sudo ?? null, 'answer without an Origin header').to.eq(null);
            expect(JSON.stringify(response.body?.errors ?? []), 'refusal without an Origin header').to.contain(
                'Permission denied'
            );
        });

        // A page of another site.
        graphql(QUERY_STATUS, {}, {headers: {Origin: 'https://sudo-e2e.example'}}).then(response => {
            expect(response.status, 'HTTP status for another origin').to.eq(403);
            expect(response.body?.data?.sudo ?? null, 'answer for another origin').to.eq(null);
        });
    });
});
