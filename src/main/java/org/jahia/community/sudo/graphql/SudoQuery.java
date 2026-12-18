package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.schema.DataFetchingEnvironment;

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
}
