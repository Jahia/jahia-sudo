package org.jahia.community.sudo.admin;

import java.time.Instant;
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
            line(text, "- " + strip(keyChange.getKey()) + ": " + value(keyChange.getOldValue()) + " -> "
                    + value(keyChange.getNewValue()));
        }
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
        return "file, author unknown";
    }

    private static String value(String value) {
        return value == null ? NOT_SET : strip(value);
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
