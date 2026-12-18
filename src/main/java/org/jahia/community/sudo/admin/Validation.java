package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.SettingsIssue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * What the validation of a form found. Immutable.
 */
public final class Validation {

    private final List<FieldError> errors;
    private final List<SettingsIssue> advisories;
    private final Set<Confirmation> missingConfirmations;

    Validation(List<FieldError> errors, List<SettingsIssue> advisories, Set<Confirmation> missingConfirmations) {
        this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
        this.advisories = Collections.unmodifiableList(new ArrayList<>(advisories));
        this.missingConfirmations = missingConfirmations.isEmpty() ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(missingConfirmations));
    }

    /** @return the values that the module would ignore or replace; a save refuses them all */
    public List<FieldError> getErrors() {
        return errors;
    }

    /** @return what the module tells about a value that it keeps, such as the guard of the root login */
    public List<SettingsIssue> getAdvisories() {
        return advisories;
    }

    /** @return the risky changes of the form that the request did not confirm */
    public Set<Confirmation> getMissingConfirmations() {
        return missingConfirmations;
    }

    public boolean hasErrors() {
        return !errors.isEmpty();
    }
}
