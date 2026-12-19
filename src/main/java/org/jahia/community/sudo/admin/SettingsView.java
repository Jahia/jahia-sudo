package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.cluster.ClusterState;
import org.jahia.community.sudo.config.SettingsIssue;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;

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
    private final List<String> emptyKeys;
    private final ClusterState clusterState;
    private final String rootLoginWhileUnavailable;

    SettingsView(SettingsForm form, List<SettingsIssue> warnings, String revision, boolean fileBacked,
            NotificationStatus notificationStatus) {
        this(form, warnings, revision, fileBacked, notificationStatus, Collections.emptyList());
    }

    SettingsView(SettingsForm form, List<SettingsIssue> warnings, String revision, boolean fileBacked,
            NotificationStatus notificationStatus, List<String> emptyKeys) {
        this.clusterState = ClusterState.SINGLE_SERVER;
        this.rootLoginWhileUnavailable = RootLoginSettings.open().whileUnavailable();
        this.form = form;
        this.emptyKeys = Collections.unmodifiableList(new ArrayList<>(emptyKeys));
        this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
        this.revision = revision;
        this.fileBacked = fileBacked;
        this.notificationStatus = notificationStatus;
    }

    /** A copy of the view with the state of this node. */
    private SettingsView(SettingsView view, ClusterState clusterState, String rootLoginWhileUnavailable) {
        this.clusterState = clusterState;
        this.rootLoginWhileUnavailable = rootLoginWhileUnavailable;
        this.form = view.form;
        this.emptyKeys = view.emptyKeys;
        this.warnings = view.warnings;
        this.revision = view.revision;
        this.fileBacked = view.fileBacked;
        this.notificationStatus = view.notificationStatus;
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

    /**
     * @return the keys that the page shows and that the file holds with an empty value, which the
     *         module refuses, ordered; a save keeps each of them until the person gives a value or
     *         removes the key on purpose
     */
    public List<String> getEmptyKeys() {
        return emptyKeys;
    }

    /**
     * @param state                     whether this node hears the other nodes of its cluster
     * @param rootLoginWhileUnavailable what the module does with the direct login of root while the
     *                                  node cannot hear the other nodes, as it reads the settings
     * @return a copy of this view with the state of this node
     */
    SettingsView withNodeState(ClusterState state, String rootLoginWhileUnavailable) {
        return new SettingsView(this, state, rootLoginWhileUnavailable);
    }

    /** @return whether this node hears the other nodes of its cluster: a node that does not grants no elevation */
    public ClusterState getClusterState() {
        return clusterState;
    }

    /**
     * @return allowed, deny-kept or open-while-unavailable: the direct login of root while this node
     *         cannot hear the other nodes, as the audit and sudo:status name it
     */
    public String getRootLoginWhileUnavailable() {
        return rootLoginWhileUnavailable;
    }
}
