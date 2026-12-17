package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import org.jahia.community.sudo.elevation.ElevationStatus;

import java.time.Instant;

/**
 * GraphQL view of the elevation of a session.
 */
@GraphQLName("SudoStatus")
@GraphQLDescription("The elevation of the current session")
public class SudoStatus {

    private final ElevationStatus status;

    public SudoStatus(ElevationStatus status) {
        this.status = status;
    }

    @GraphQLField
    @GraphQLName("elevated")
    @GraphQLDescription("True if the requests of the session run as another account")
    public boolean isElevated() {
        return status.isElevated();
    }

    @GraphQLField
    @GraphQLName("realUser")
    @GraphQLDescription("Name of the user that is signed in; null for an anonymous request")
    public String getRealUser() {
        return status.getRealUser();
    }

    @GraphQLField
    @GraphQLName("targetUser")
    @GraphQLDescription("Name of the account that the session acts as; null when not elevated")
    public String getTargetUser() {
        return status.getTargetUser();
    }

    @GraphQLField
    @GraphQLName("expiresAt")
    @GraphQLDescription("End of the elevation, as an ISO-8601 instant; null when not elevated")
    public String getExpiresAt() {
        return status.isElevated() ? Instant.ofEpochMilli(status.getExpiresAt()).toString() : null;
    }

    @GraphQLField
    @GraphQLName("remainingSeconds")
    @GraphQLDescription("Seconds before the elevation ends; 0 when not elevated")
    public int getRemainingSeconds() {
        return (int) Math.min(Integer.MAX_VALUE, status.getRemainingSeconds());
    }
}
