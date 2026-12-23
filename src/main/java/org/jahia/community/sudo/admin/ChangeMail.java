package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.audit.SafeText;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * The text of the mail about a change of the configuration. Plain text.
 * <p>
 * The subject is fixed: no value of the configuration nor of a user goes into a header. Every line
 * break is removed from each value that goes into the body, so that a value cannot add a line that
 * looks like another one.
 */
final class ChangeMail {

    static final String SUBJECT = "Jahia: the configuration of the Sudo module changed";
    /** The entries of a list that the mail names as added, and as removed, at most. */
    static final int MAX_ENTRIES = 50;
    static final String NOT_SET = "(not set)";
    /** An empty value, which the module refuses: it differs from a key that is not set. */
    static final String EMPTY = "(empty: a value that the module refuses)";
    private static final int MAX_VALUE_LENGTH = 2000;
    private static final String NEW_LINE = "\n";

    private ChangeMail() {
        // static helpers only
    }

    /** @return the body of the mail about one change */
    static String body(ConfigChange change, ServerIdentity server) {
        return body(List.of(change), server);
    }

    /** @return the body of the mail about the changes of a burst, oldest first */
    static String body(List<ConfigChange> changes, ServerIdentity server) {
        StringBuilder text = new StringBuilder();
        line(text, "The configuration of the Sudo module changed on a Jahia server.");
        line(text, "");
        line(text, "Server: " + strip(server.getHostName()));
        if (server.getClusterNodeId() != null) {
            line(text, "Cluster node: " + strip(server.getClusterNodeId()));
        }
        for (int i = 0; i < changes.size(); i++) {
            if (changes.size() > 1) {
                line(text, "");
                line(text, "Change " + (i + 1) + " of " + changes.size() + ":");
            }
            change(text, changes.get(i), server.getClusterNodeId() != null);
        }
        line(text, "");
        line(text, changes.size() > 1 ? "These changes ended every elevation." : "This change ended every elevation.");
        if (isLastMail(changes)) {
            line(text, "Notifications of a change are now off: this is the last mail about a change.");
        }
        line(text, "If you did not expect this change, check the file org.jahia.community.sudo.cfg in"
                + " karaf/etc and the audit log of the module.");
        return text.toString();
    }

    private static void change(StringBuilder text, ConfigChange change, boolean isCluster) {
        line(text, "Time: " + Instant.ofEpochMilli(change.getTime()) + " (UTC)");
        line(text, "Origin: " + origin(change, isCluster));
        line(text, "");
        line(text, "Changed keys (old value -> new value):");
        for (KeyChange keyChange : change.getChanges()) {
            line(text, "- " + value(keyChange.getKey()) + ": " + value(keyChange.getKey(), keyChange.getOldValue())
                    + " -> " + value(keyChange.getKey(), keyChange.getNewValue()));
            if (ConfigProperties.isListKey(keyChange.getKey())) {
                entries(text, keyChange);
            }
        }
    }

    /**
     * The entries that a list gained and lost, each one cleaned on its own: a long value cannot
     * hide an entry at its end, past the cut of the value.
     */
    private static void entries(StringBuilder text, KeyChange keyChange) {
        List<String> before = RuleReader.split(keyChange.getOldValue());
        List<String> after = RuleReader.split(keyChange.getNewValue());
        List<String> added = new ArrayList<>(new LinkedHashSet<>(after));
        added.removeAll(before);
        List<String> removed = new ArrayList<>(new LinkedHashSet<>(before));
        removed.removeAll(after);
        line(text, "  added: " + entryList(added));
        line(text, "  removed: " + entryList(removed));
    }

    private static String entryList(List<String> entries) {
        if (entries.isEmpty()) {
            return "(none)";
        }
        List<String> shown = new ArrayList<>();
        entries.stream().limit(MAX_ENTRIES).forEach(entry -> shown.add(value(entry)));
        String list = String.join(", ", shown);
        int left = entries.size() - shown.size();
        return left > 0 ? list + ", [and " + left + " more entries]" : list;
    }

    /** The notifications are off after the last change of the burst, and a change of it turned them off. */
    private static boolean isLastMail(List<ConfigChange> changes) {
        ConfigChange last = changes.get(changes.size() - 1);
        return !last.isNotifyAfter() && changes.stream().anyMatch(ConfigChange::isLastNotification);
    }

    /**
     * In a cluster, a change of the file of another node reaches this node as a change of its own
     * file: the module cannot tell the two apart, and the mail says so.
     */
    private static String origin(ConfigChange change, boolean isCluster) {
        switch (change.getOrigin()) {
            case PAGE:
                return "page of the administration, saved by " + strip(change.getUser());
            case CLUSTER:
                return "page of the administration on the cluster node " + strip(change.getNode()) + ", saved by "
                        + strip(change.getUser()) + " (as that node announced)";
            case OFFLINE:
                return isCluster
                        ? "changed while the module was not running on this node: the file of this node or a change"
                                + " of another node of the cluster, author unknown"
                        : "file, changed while the module was not running, author unknown";
            default:
                return isCluster ? "file of this node or of another node of the cluster, author unknown"
                        : "file, author unknown";
        }
    }

    /**
     * A value of a key: a key that is not set names the value that the module uses instead, so that
     * a removed key shows what it now means.
     */
    private static String value(String key, String value) {
        String defaultText = ConfigProperties.defaultText(key);
        if (value == null && defaultText != null) {
            return "(not set: the module uses its default, " + (defaultText.isEmpty() ? "none" : strip(defaultText)) + ")";
        }
        return value(value);
    }

    /** A value of the configuration: a value that is cut says so, and by how much. */
    private static String value(String value) {
        if (value == null) {
            return NOT_SET;
        }
        if (value.isEmpty()) {
            return EMPTY;
        }
        String stripped = strip(value);
        int left = value.length() - MAX_VALUE_LENGTH;
        return left > 0 ? stripped + " [cut: " + left + " more characters]" : stripped;
    }

    private static void line(StringBuilder text, String line) {
        text.append(line).append(NEW_LINE);
    }

    /**
     * @return the text cut to a reasonable length, each line break, control character or character
     *         that reorders or hides text (see {@link SafeText#isUnsafe(int)}) replaced by a space;
     *         "-" for null
     */
    static String strip(String value) {
        if (value == null) {
            return "-";
        }
        String cut = value.length() > MAX_VALUE_LENGTH ? value.substring(0, MAX_VALUE_LENGTH) : value;
        return SafeText.replaceUnsafe(cut, ' ');
    }
}
