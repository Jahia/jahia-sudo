package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;

/**
 * GraphQL view of a warning of the configuration, or of a value that a save refuses.
 */
@GraphQLName("SudoSettingsIssue")
@GraphQLDescription("A warning about a value of the configuration, or a value that a save refuses")
public class GqlSudoIssue {

    private final String field;
    private final String code;
    private final String message;
    private final boolean advisory;

    public GqlSudoIssue(String field, String code, String message) {
        this(field, code, message, false);
    }

    public GqlSudoIssue(String field, String code, String message, boolean advisory) {
        this.field = field;
        this.code = code;
        this.message = message;
        this.advisory = advisory;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("field")
    @GraphQLDescription("The key of the configuration; for a rule of a save, rules.<index>.<attribute>")
    public String getField() {
        return field;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("code")
    @GraphQLDescription("What is wrong, such as OUT_OF_RANGE, INVALID_USER or DENY_IGNORED")
    public String getCode() {
        return code;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("message")
    @GraphQLDescription("The message for the operator, in English, as the log shows it")
    public String getMessage() {
        return message;
    }

    @GraphQLField
    @GraphQLName("advisory")
    @GraphQLDescription("True if the module still uses the value and only tells about a consequence")
    public boolean isAdvisory() {
        return advisory;
    }
}
