package org.jahia.community.sudo.config;

import java.util.Objects;

/**
 * One thing that the operator should fix in the configuration: the key that it is about, a code,
 * and a message in words. Immutable.
 */
public final class SettingsIssue {

    private final String field;
    private final IssueCode code;
    private final String message;

    public SettingsIssue(String field, IssueCode code, String message) {
        this.field = Objects.requireNonNull(field, "field");
        this.code = Objects.requireNonNull(code, "code");
        this.message = Objects.requireNonNull(message, "message");
    }

    /**
     * @return the key of the configuration that the issue is about; for a rule, rule.&lt;id&gt;.&lt;attribute&gt;
     */
    public String getField() {
        return field;
    }

    public IssueCode getCode() {
        return code;
    }

    /** @return the message for the operator, as the log and sudo:status show it */
    public String getMessage() {
        return message;
    }

    @Override
    public String toString() {
        return field + " " + code + ": " + message;
    }
}
