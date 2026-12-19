package org.jahia.community.sudo.admin;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * A save of the page: the form, the revision that the page read, and the risky changes that the
 * person confirmed. Immutable.
 */
public final class SaveRequest {

    private final SettingsForm form;
    private final String revision;
    private final Set<Confirmation> confirmed;
    private final Set<String> removeKeys;

    public SaveRequest(SettingsForm form, String revision, Set<Confirmation> confirmed) {
        this(form, revision, confirmed, Collections.emptySet());
    }

    /**
     * @param removeKeys the keys that the file holds with an empty value and that the person chose to
     *                   remove, so that the module uses their default
     */
    public SaveRequest(SettingsForm form, String revision, Set<Confirmation> confirmed, Set<String> removeKeys) {
        this.form = form;
        this.revision = revision == null ? "" : revision;
        this.confirmed = confirmed == null || confirmed.isEmpty() ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(confirmed));
        this.removeKeys = removeKeys == null ? Collections.emptySet()
                : Collections.unmodifiableSet(new TreeSet<>(removeKeys));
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

    /** @return the keys with an empty value in the file that the save may remove; cannot be modified */
    public Set<String> getRemoveKeys() {
        return removeKeys;
    }
}
