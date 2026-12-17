package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLTypeExtension;
import org.jahia.modules.graphql.provider.dxm.DXGraphQLProvider;

/**
 * Adds the single entry point of the module to the root mutation type.
 */
@GraphQLTypeExtension(DXGraphQLProvider.Mutation.class)
public final class SudoMutationExtension {

    private SudoMutationExtension() {
        // not instantiated
    }

    @GraphQLField
    @GraphQLName("sudo")
    @GraphQLDescription("Temporary privilege elevation: start and end an elevation")
    public static SudoMutation sudo() {
        return new SudoMutation();
    }
}
