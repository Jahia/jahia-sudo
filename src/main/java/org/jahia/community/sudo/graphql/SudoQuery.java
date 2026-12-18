package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import graphql.schema.DataFetchingEnvironment;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Read operations of the module.
 */
@GraphQLName("SudoQuery")
@GraphQLDescription("Temporary privilege elevation: read operations")
public class SudoQuery {

    @GraphQLField
    @GraphQLName("status")
    @GraphQLDescription("Whether the current session is elevated, to which account, and for how long")
    public SudoStatus status(DataFetchingEnvironment environment) {
        return new SudoStatus(SudoGraphQL.service().status(SudoGraphQL.request(environment)));
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("targets")
    @GraphQLDescription("The accounts that the signed-in user may act as, with the proofs that the rules accept. "
            + "The answer is about the user of the HTTP session, also during an elevation. It is empty when no rule "
            + "names this user, for root, for a request without a session sign-in, and when the module is disabled")
    public List<SudoTarget> targets(DataFetchingEnvironment environment) {
        return SudoGraphQL.service().targets(SudoGraphQL.request(environment)).stream()
                .map(SudoTarget::new).collect(Collectors.toList());
    }
}
