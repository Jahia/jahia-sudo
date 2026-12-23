package org.jahia.community.sudo.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Collects the issues that the parsers of the configuration find, in the order in which they find
 * them. Used during one reading only: it is not shared between threads.
 */
public final class SettingsIssues {

    private final List<SettingsIssue> issues = new ArrayList<>();

    /**
     * @param field   the key of the configuration that the issue is about
     * @param code    what is wrong
     * @param message the message for the operator
     */
    public void add(String field, IssueCode code, String message) {
        issues.add(new SettingsIssue(field, code, message));
    }

    /** @return the issues found so far; cannot be modified */
    public List<SettingsIssue> all() {
        return Collections.unmodifiableList(new ArrayList<>(issues));
    }

    /** @return the message of each issue, in order */
    public List<String> messages() {
        List<String> messages = new ArrayList<>(issues.size());
        issues.forEach(issue -> messages.add(issue.getMessage()));
        return messages;
    }
}
