package org.jahia.community.sudo.admin;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * A save of the page: the form, the revision that the page read, and the risky changes that the
 * person confirmed. Immutable.
 */
public final class SaveRequest {

    private final SettingsForm form;
    private final String revision;
    private final Set<Confirmation> confirmed;

    public SaveRequest(SettingsForm form, String revision, Set<Confirmation> confirmed) {
        this.form = form;
        this.revision = revision == null ? "" : revision;
        this.confirmed = confirmed == null || confirmed.isEmpty() ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(confirmed));
    }

    public SettingsForm getForm() {
        return form;
    }

    public String getRevision() {
        return revision;
    }

    public Set<Confirmation> getConfirmed() {
        return confirmed;
    }
}
