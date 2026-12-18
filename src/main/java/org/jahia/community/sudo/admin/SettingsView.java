package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.SettingsIssue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the page of the settings reads: the values, the warnings of the module, the state of the
 * notifications, and the revision to send back with a save. Immutable.
 */
public final class SettingsView {

    private final SettingsForm form;
    private final List<SettingsIssue> warnings;
    private final String revision;
    private final boolean fileBacked;
    private final NotificationStatus notificationStatus;

    SettingsView(SettingsForm form, List<SettingsIssue> warnings, String revision, boolean fileBacked,
            NotificationStatus notificationStatus) {
        this.form = form;
        this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
        this.revision = revision;
        this.fileBacked = fileBacked;
        this.notificationStatus = notificationStatus;
    }

    public SettingsForm getForm() {
        return form;
    }

    /** @return the warnings that sudo:status shows for this configuration */
    public List<SettingsIssue> getWarnings() {
        return warnings;
    }

    public String getRevision() {
        return revision;
    }

    /** @return true if a file of karaf/etc holds the configuration */
    public boolean isFileBacked() {
        return fileBacked;
    }

    public NotificationStatus getNotificationStatus() {
        return notificationStatus;
    }
}
