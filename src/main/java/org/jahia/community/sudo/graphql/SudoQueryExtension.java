package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLTypeExtension;
import org.jahia.modules.graphql.provider.dxm.DXGraphQLProvider;

/**
 * Adds the single entry point of the module to the root query type.
 */
@GraphQLTypeExtension(DXGraphQLProvider.Query.class)
public final class SudoQueryExtension {

    private SudoQueryExtension() {
        // not instantiated
    }

    @GraphQLField
    @GraphQLName("sudo")
    @GraphQLDescription("Temporary privilege elevation: read operations")
    public static SudoQuery sudo() {
        return new SudoQuery();
    }
}
