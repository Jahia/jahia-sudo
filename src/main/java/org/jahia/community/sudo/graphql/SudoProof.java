package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.community.sudo.elevation.ProofOption;

/**
 * GraphQL view of a type of proof that a rule accepts.
 */
@GraphQLName("SudoProof")
@GraphQLDescription("A type of proof that a rule accepts for a target account")
public class SudoProof {

    private final ProofOption option;

    public SudoProof(ProofOption option) {
        this.option = option;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("type")
    @GraphQLDescription("The type of proof, for the argument 'proof' of elevate: 'password' or 'totp'")
    public String getType() {
        return option.getType();
    }

    @GraphQLField
    @GraphQLName("available")
    @GraphQLDescription("True if this server can check this type of proof now")
    public boolean isAvailable() {
        return option.isAvailable();
    }
}
