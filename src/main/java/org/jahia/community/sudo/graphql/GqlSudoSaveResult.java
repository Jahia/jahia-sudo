package org.jahia.community.sudo.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.community.sudo.admin.SaveOutcome;

import java.util.List;
import java.util.stream.Collectors;

/**
 * GraphQL view of the result of a save of the settings.
 */
@GraphQLName("SudoSettingsSaveResult")
@GraphQLDescription("The result of a save of the settings of the module")
public class GqlSudoSaveResult {

    private final SaveOutcome outcome;

    public GqlSudoSaveResult(SaveOutcome outcome) {
        this.outcome = outcome;
    }

    @GraphQLField
    @GraphQLName("success")
    @GraphQLDescription("True if the configuration holds the values of the form")
    public boolean isSuccess() {
        return outcome.isSuccess();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("status")
    @GraphQLDescription("SAVED, UNCHANGED, INVALID, CONFIRMATION_REQUIRED, CONFLICT or FAILED")
    public String getStatus() {
        return outcome.getStatus().name();
    }

    @GraphQLField
    @GraphQLName("revision")
    @GraphQLDescription("The revision of the configuration after the save, or now when nothing was written")
    public String getRevision() {
        return outcome.getRevision();
    }

    @GraphQLField
    @GraphQLName("applied")
    @GraphQLDescription("True if the module read the new configuration before this answer")
    public boolean isApplied() {
        return outcome.isApplied();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("fieldErrors")
    @GraphQLDescription("The values that the module would ignore or replace, by field")
    public List<GqlSudoIssue> getFieldErrors() {
        return outcome.getErrors().stream()
                .map(error -> new GqlSudoIssue(error.getField(), error.getCode(), error.getMessage()))
                .collect(Collectors.toList());
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("confirmations")
    @GraphQLDescription("The risky changes to confirm: ROOT_LOGIN_DENY, NO_RULE")
    public List<String> getConfirmations() {
        return outcome.getConfirmations().stream().map(Enum::name).collect(Collectors.toList());
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLName("warnings")
    @GraphQLDescription("What the module tells about a value that it keeps, such as DENY_IGNORED")
    public List<GqlSudoIssue> getWarnings() {
        return outcome.getAdvisories().stream()
                .map(issue -> new GqlSudoIssue(issue.getField(), issue.getCode().name(), issue.getMessage()))
                .collect(Collectors.toList());
    }
}
