package org.jahia.community.sudo.admin;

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
            change(text, changes.get(i));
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

    private static void change(StringBuilder text, ConfigChange change) {
        line(text, "Time: " + Instant.ofEpochMilli(change.getTime()) + " (UTC)");
        line(text, "Origin: " + origin(change));
        line(text, "");
        line(text, "Changed keys (old value -> new value):");
        for (KeyChange keyChange : change.getChanges()) {
            line(text, "- " + value(keyChange.getKey()) + ": " + value(keyChange.getOldValue()) + " -> "
                    + value(keyChange.getNewValue()));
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

    private static String origin(ConfigChange change) {
        if (change.getOrigin() == ConfigChange.Origin.PAGE) {
            return "page of the administration, saved by " + strip(change.getUser());
        }
        if (change.getOrigin() == ConfigChange.Origin.OFFLINE) {
            return "file, changed while the module was not running, author unknown";
        }
        return "file, author unknown";
    }

    /** A value of the configuration: a value that is cut says so, and by how much. */
    private static String value(String value) {
        if (value == null) {
            return NOT_SET;
        }
        String stripped = strip(value);
        int left = value.length() - MAX_VALUE_LENGTH;
        return left > 0 ? stripped + " [cut: " + left + " more characters]" : stripped;
    }

    private static void line(StringBuilder text, String line) {
        text.append(line).append(NEW_LINE);
    }

    /**
     * @return the text without line breaks nor other control characters, each one replaced by a
     *         space, and cut to a reasonable length; "-" for null
     */
    static String strip(String value) {
        if (value == null) {
            return "-";
        }
        String cut = value.length() > MAX_VALUE_LENGTH ? value.substring(0, MAX_VALUE_LENGTH) : value;
        StringBuilder stripped = new StringBuilder(cut.length());
        for (int i = 0; i < cut.length(); i++) {
            char c = cut.charAt(i);
            int type = Character.getType(c);
            boolean breaksALine = Character.isISOControl(c) || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR;
            stripped.append(breaksALine ? ' ' : c);
        }
        return stripped.toString();
    }
}
