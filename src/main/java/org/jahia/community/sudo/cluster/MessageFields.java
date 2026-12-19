package org.jahia.community.sudo.cluster;

import org.jahia.community.sudo.audit.SafeText;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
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
    /** The SHA-256 digest of the path of a user, as a grant names it. */
    private static final Pattern DIGEST = REVISION;
    /** One ended elevation: its identifier, its expiry and its epoch. */
    private static final Pattern ENDED = Pattern.compile("([0-9a-f]{32}):([1-9]\\d{0,18}):(0|[1-9]\\d{0,18})");
    private static final String LIST_SEPARATOR = ",";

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
                return isUser(kind, value);
            case ClusterMessage.FIELD_ELEVATIONS:
                return !parseEnded(value).isEmpty();
            default:
                return false;
        }
    }

    /**
     * @param elevations from 1 to {@link ClusterMessage#MAX_ENDED} elevations, each one once
     * @return the value of the field elevations
     * @throws IllegalArgumentException when the list is empty, too long or names an elevation twice
     */
    static String joinEnded(List<EndedElevation> elevations) {
        Set<String> ids = new HashSet<>();
        elevations.forEach(elevation -> ids.add(elevation.getId()));
        if (elevations.isEmpty() || elevations.size() > ClusterMessage.MAX_ENDED || ids.size() != elevations.size()) {
            throw new IllegalArgumentException("Invalid list of ended elevations");
        }
        List<String> items = new ArrayList<>();
        elevations.forEach(elevation -> items.add(elevation.toString()));
        return String.join(LIST_SEPARATOR, items);
    }

    /**
     * @param value the value of the field elevations
     * @return the elevations that it names; empty when the value is not valid: not a list of 1 to
     *         {@link ClusterMessage#MAX_ENDED} elevations, each one once
     */
    static List<EndedElevation> parseEnded(String value) {
        String[] items = value.split(LIST_SEPARATOR, -1);
        if (items.length > ClusterMessage.MAX_ENDED) {
            return List.of();
        }
        List<EndedElevation> elevations = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (String item : items) {
            Matcher matcher = ENDED.matcher(item);
            if (!matcher.matches() || !ids.add(matcher.group(1))) {
                return List.of();
            }
            try {
                elevations.add(new EndedElevation(matcher.group(1), Long.parseLong(matcher.group(2)),
                        Long.parseLong(matcher.group(3))));
            } catch (IllegalArgumentException e) {
                // covers NumberFormatException: a number beyond the largest long
                return List.of();
            }
        }
        return List.copyOf(elevations);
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

    /** The field user: the path of a failure, the digest of the path of a grant, the name of a save. */
    private static boolean isUser(MessageKind kind, String value) {
        if (kind == MessageKind.GRANTED) {
            return DIGEST.matcher(value).matches();
        }
        return kind == MessageKind.FAILURE ? isPath(value) : isName(value);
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
