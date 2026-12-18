package org.jahia.community.sudo.cluster;

import org.jahia.community.sudo.audit.SafeText;

import java.util.regex.Pattern;

/**
 * The checks of each field of a cluster message. A message comes from another node: each value is
 * checked as input, whatever the node that sends it.
 */
final class MessageFields {

    static final int MAX_PATH_LENGTH = 512;
    static final int MAX_NAME_LENGTH = 255;
    private static final Pattern NODE = Pattern.compile("[A-Za-z0-9._:@-]{1,100}");
    private static final Pattern EPOCH = Pattern.compile("[1-9]\\d{0,18}");
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");

    private MessageFields() {
        // static helpers only
    }

    /** @return true if the identifier can name a node of the cluster in a message */
    static boolean isNode(String value) {
        return value != null && NODE.matcher(value).matches();
    }

    /**
     * @param kind  the kind of the message, which tells what the field user holds
     * @param key   the name of the field
     * @param value its value, decoded
     * @return true if the value is valid for this field of this kind of message
     */
    static boolean isValid(MessageKind kind, String key, String value) {
        if (value == null) {
            return false;
        }
        switch (key) {
            case ClusterMessage.FIELD_EPOCH:
                return isEpoch(value);
            case ClusterMessage.FIELD_REASON:
                return EpochReason.fromLabel(value).isPresent();
            case ClusterMessage.FIELD_REVISION:
                return REVISION.matcher(value).matches();
            case ClusterMessage.FIELD_USER:
                return kind == MessageKind.FAILURE ? isPath(value) : isName(value);
            default:
                return false;
        }
    }

    private static boolean isEpoch(String value) {
        if (!EPOCH.matcher(value).matches()) {
            return false;
        }
        try {
            return Long.parseLong(value) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** A JCR path of a user: absolute, of a bounded length, with no character that hides text. */
    private static boolean isPath(String value) {
        return value.length() <= MAX_PATH_LENGTH && value.startsWith("/") && isSafe(value);
    }

    /** The name of a user: not blank, of a bounded length, with no character that hides text. */
    private static boolean isName(String value) {
        return value.length() <= MAX_NAME_LENGTH && !value.trim().isEmpty() && isSafe(value);
    }

    private static boolean isSafe(String value) {
        return value.codePoints().noneMatch(SafeText::isUnsafe);
    }
}
