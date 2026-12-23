package org.jahia.community.sudo.admin;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * A save of the page: the form, the revision that the page read, the risky changes that the
 * person confirmed, and the fields that the request omits. Immutable.
 */
public final class SaveRequest implements SaveInput {

    private final SettingsForm form;
    private final String revision;
    private final Set<Confirmation> confirmed;
    private final Set<String> removeKeys;
    private final Set<FormField> omitted;

    public SaveRequest(SettingsForm form, String revision, Set<Confirmation> confirmed) {
        this(form, revision, confirmed, Collections.emptySet());
    }

    /**
     * @param removeKeys the keys that the file holds with an empty value and that the person chose to
     *                   remove, so that the module uses their default
     */
    public SaveRequest(SettingsForm form, String revision, Set<Confirmation> confirmed, Set<String> removeKeys) {
        this(form, revision, confirmed, removeKeys, Collections.emptySet());
    }

    /**
     * @param omitted the fields that the request does not give: each one keeps the value that the
     *                configuration holds
     * @throws NullPointerException when a key to remove is null: the caller checks its input
     */
    public SaveRequest(SettingsForm form, String revision, Set<Confirmation> confirmed, Set<String> removeKeys,
            Set<FormField> omitted) {
        this.form = form;
        this.revision = revision == null ? "" : revision;
        this.confirmed = confirmed == null || confirmed.isEmpty() ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(confirmed));
        this.removeKeys = removeKeys == null ? Collections.emptySet()
                : Collections.unmodifiableSet(new TreeSet<>(removeKeys));
        this.omitted = omitted == null || omitted.isEmpty() ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(omitted));
    }

    /** @return this save: it was read already */
    @Override
    public SaveRequest toRequest() {
        return this;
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

    /** @return the fields that the request omits, which keep their stored value; cannot be modified */
    public Set<FormField> getOmitted() {
        return omitted;
    }
}
