package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.SettingsIssue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The result of a save. Immutable.
 */
public final class SaveOutcome {

    /** What happened to a save. Part of the GraphQL API. */
    public enum Status {
        /** The configuration holds the new values. */
        SAVED,
        /** The form holds the values of the configuration: nothing was written. */
        UNCHANGED,
        /** A value would be ignored or replaced by the module: nothing was written. */
        INVALID,
        /** A risky change needs a confirmation: nothing was written. */
        CONFIRMATION_REQUIRED,
        /** The configuration changed since the page read it: nothing was written. */
        CONFLICT,
        /** The configuration could not be written. */
        FAILED
    }

    private final Status status;
    private final String revision;
    private final List<FieldError> errors;
    private final Set<Confirmation> confirmations;
    private final List<SettingsIssue> advisories;
    private final boolean applied;

    private SaveOutcome(Status status, String revision, Validation validation, boolean applied) {
        this.status = status;
        this.revision = revision;
        this.errors = validation == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(validation.getErrors()));
        this.confirmations = validation == null || validation.getMissingConfirmations().isEmpty()
                ? Collections.emptySet() : Collections.unmodifiableSet(EnumSet.copyOf(validation.getMissingConfirmations()));
        this.advisories = validation == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(validation.getAdvisories()));
        this.applied = applied;
    }

    static SaveOutcome saved(String revision, Validation validation, boolean applied) {
        return new SaveOutcome(Status.SAVED, revision, validation, applied);
    }

    static SaveOutcome unchanged(String revision) {
        return new SaveOutcome(Status.UNCHANGED, revision, null, true);
    }

    static SaveOutcome refused(Status status, String revision, Validation validation) {
        return new SaveOutcome(status, revision, validation, false);
    }

    public Status getStatus() {
        return status;
    }

    /** @return the revision of the configuration after the save, or now when nothing was written */
    public String getRevision() {
        return revision;
    }

    /** @return the values that the module would ignore or replace */
    public List<FieldError> getErrors() {
        return errors;
    }

    /** @return the risky changes that need a confirmation */
    public Set<Confirmation> getConfirmations() {
        return confirmations;
    }

    /** @return what the module tells about a value that it keeps, such as the guard of the root login */
    public List<SettingsIssue> getAdvisories() {
        return advisories;
    }

    /** @return true if the module read the new configuration before the answer */
    public boolean isApplied() {
        return applied;
    }

    public boolean isSuccess() {
        return status == Status.SAVED || status == Status.UNCHANGED;
    }
}
