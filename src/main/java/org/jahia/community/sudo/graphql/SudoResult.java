package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import org.jahia.community.sudo.elevation.ElevationResult;

/**
 * GraphQL view of the outcome of a call that changes the elevation of a session.
 */
@GraphQLName("SudoResult")
@GraphQLDescription("Outcome of a sudo operation")
public class SudoResult {

    private final ElevationResult result;

    public SudoResult(ElevationResult result) {
        this.result = result;
    }

    @GraphQLField
    @GraphQLName("success")
    @GraphQLDescription("True if the operation was done")
    public boolean isSuccess() {
        return result.isSuccess();
    }

    @GraphQLField
    @GraphQLName("error")
    @GraphQLDescription("Why the operation was refused: DISABLED, NOT_SESSION_AUTHENTICATED, ALREADY_ROOT, "
            + "NOT_ALLOWED, PROOF_UNAVAILABLE, PROOF_FAILED, THROTTLED, TARGET_UNAVAILABLE, CLUSTER_UNAVAILABLE or "
            + "ELEVATION_LIMIT; null on success")
    public String getError() {
        return result.getError() == null ? null : result.getError().name();
    }

    @GraphQLField
    @GraphQLName("status")
    @GraphQLDescription("The elevation of the session after the operation")
    public SudoStatus getStatus() {
        return new SudoStatus(result.getStatus());
    }
}
