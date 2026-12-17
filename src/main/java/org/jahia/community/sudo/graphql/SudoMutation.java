package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import graphql.schema.DataFetchingEnvironment;

/**
 * Operations that change the elevation of the current session.
 */
@GraphQLName("SudoMutation")
@GraphQLDescription("Temporary privilege elevation: start and end an elevation")
public class SudoMutation {

    @GraphQLField
    @GraphQLName("elevate")
    @GraphQLDescription("Proves the identity of the signed-in user again and, if a rule allows it, runs the "
            + "next requests of the session as the target account for a limited time. Send the value as a "
            + "GraphQL variable, never inside the query text.")
    public SudoResult elevate(
            @GraphQLName("value") @GraphQLNonNull @GraphQLDescription("The proof: the user's own password, or a code") String value,
            @GraphQLName("proof") @GraphQLDescription("Type of the proof; 'password' when omitted") String proof,
            @GraphQLName("target") @GraphQLDescription("Account to act as; 'root' when omitted") String target,
            DataFetchingEnvironment environment) {
        return new SudoResult(SudoGraphQL.service().elevate(SudoGraphQL.request(environment), proof, value, target));
    }

    @GraphQLField
    @GraphQLName("drop")
    @GraphQLDescription("Ends the elevation of the current session at once")
    public SudoResult drop(DataFetchingEnvironment environment) {
        return new SudoResult(SudoGraphQL.service().drop(SudoGraphQL.request(environment)));
    }
}
