package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.community.sudo.elevation.ElevationTarget;

import java.util.List;
import java.util.stream.Collectors;

/**
 * GraphQL view of an account that the signed-in user may act as.
 */
@GraphQLName("SudoTarget")
@GraphQLDescription("An account that the signed-in user may act as, and the proofs that the rules accept for it")
public class SudoTarget {

    private final ElevationTarget target;

    public SudoTarget(ElevationTarget target) {
        this.target = target;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("name")
    @GraphQLDescription("Name of the account, for the argument 'target' of elevate")
    public String getName() {
        return target.getName();
    }

    @GraphQLField
    @GraphQLName("durationSeconds")
    @GraphQLDescription("How long an elevation to this account lasts, in seconds")
    public int getDurationSeconds() {
        return (int) Math.min(Integer.MAX_VALUE, target.getDurationSeconds());
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("proofs")
    @GraphQLDescription("The types of proof that the rules accept for this account")
    public List<SudoProof> getProofs() {
        return target.getProofs().stream().map(SudoProof::new).collect(Collectors.toList());
    }
}
