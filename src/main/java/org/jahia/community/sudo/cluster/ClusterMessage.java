package org.jahia.community.sudo.cluster;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * A message between the nodes of a cluster. Immutable.
 * <p>
 * It travels as one string, so that another node can read it whatever the version of this module
 * there: a class of the module could not be read on another node. The string is
 * {@code sudo1;kind=<kind>;node=<node>;<field>=<value>...}, each value encoded as in a URL. A
 * message names facts; it never carries a right. A node can end elevations, count a failed proof,
 * count a grant, name the author of a save or acknowledge a revocation with a message, and nothing
 * else.
 * <p>
 * A message that the module builds is one that every node reads back whole: a value that a field
 * refuses, or a message longer than {@link #MAX_LENGTH} once encoded, is not built at all. A
 * message is never cut.
 */
public final class ClusterMessage {

    static final String FIELD_KIND = "kind";
    static final String FIELD_NODE = "node";
    static final String FIELD_EPOCH = "epoch";
    static final String FIELD_REASON = "reason";
    static final String FIELD_USER = "user";
    static final String FIELD_REVISION = "revision";
    static final String FIELD_ELEVATIONS = "elevations";
    /** A message is small: one line of facts. A longer one is not read. */
    static final int MAX_LENGTH = 2048;
    /** The elevations that one message can name: the longest list stays under {@link #MAX_LENGTH}. */
    public static final int MAX_ENDED = 20;
    private static final String PREFIX = "sudo1";
    private static final String SEPARATOR = ";";
    private static final Pattern SEPARATOR_PATTERN = Pattern.compile(SEPARATOR);
    private static final String ENCODING = StandardCharsets.UTF_8.name();

    private final MessageKind kind;
    private final String node;
    private final Map<String, String> fields;
    private final String encoded;

    /** @throws IllegalArgumentException when a value is not valid, or when the message is too long */
    private ClusterMessage(MessageKind kind, String node, Map<String, String> fields) {
        if (!MessageFields.isNode(node)) {
            throw new IllegalArgumentException("Invalid node identifier");
        }
        if (!fields.keySet().equals(kind.fields())) {
            throw new IllegalArgumentException("Invalid fields for " + kind);
        }
        fields.forEach((key, value) -> {
            if (!MessageFields.isValid(kind, key, value)) {
                throw new IllegalArgumentException("Invalid value of " + key);
            }
        });
        this.kind = kind;
        this.node = node;
        this.fields = Collections.unmodifiableMap(new TreeMap<>(fields));
        this.encoded = encode(kind, node, this.fields);
        if (encoded.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("A message of " + kind + " longer than " + MAX_LENGTH);
        }
    }

    /** Every elevation granted before the epoch is ended. */
    public static ClusterMessage epoch(String node, long epoch, EpochReason reason) {
        return new ClusterMessage(MessageKind.EPOCH, node,
                Map.of(FIELD_EPOCH, Long.toString(epoch), FIELD_REASON, reason.label()));
    }

    /** The node starts and asks for the revocation epoch of the others. */
    public static ClusterMessage sync(String node) {
        return new ClusterMessage(MessageKind.SYNC, node, Map.of());
    }

    /** A proof of the user failed on the node. */
    public static ClusterMessage failure(String node, String userPath) {
        return new ClusterMessage(MessageKind.FAILURE, node, Map.of(FIELD_USER, userPath));
    }

    /**
     * The node granted an elevation to the user: it counts in the budget of grants of the user.
     *
     * @param userDigest the SHA-256 digest of the path of the user, in lower-case hexadecimal
     */
    public static ClusterMessage granted(String node, String userDigest) {
        return new ClusterMessage(MessageKind.GRANTED, node, Map.of(FIELD_USER, userDigest));
    }

    /** The user saves the settings from the page on the node; the revision is the one of the new settings. */
    public static ClusterMessage saved(String node, String user, String revision) {
        return new ClusterMessage(MessageKind.SAVED, node, Map.of(FIELD_USER, user, FIELD_REVISION, revision));
    }

    /** The node ended its elevations for the revocation of this epoch: an answer to the node that revoked. */
    public static ClusterMessage ack(String node, long epoch) {
        return new ClusterMessage(MessageKind.ACK, node, Map.of(FIELD_EPOCH, Long.toString(epoch)));
    }

    /**
     * The node ended these elevations one by one, before their expiry.
     *
     * @param elevations from 1 to {@link #MAX_ENDED} elevations, each one once
     */
    public static ClusterMessage ended(String node, List<EndedElevation> elevations) {
        return new ClusterMessage(MessageKind.ENDED, node, Map.of(FIELD_ELEVATIONS, MessageFields.joinEnded(elevations)));
    }

    public MessageKind getKind() {
        return kind;
    }

    /** @return the identifier of the node that sent the message */
    public String getNode() {
        return node;
    }

    /** @return the epoch of an {@link MessageKind#EPOCH} or {@link MessageKind#ACK} message; 0 for another kind */
    public long getEpoch() {
        String epoch = fields.get(FIELD_EPOCH);
        return epoch == null ? 0L : Long.parseLong(epoch);
    }

    /** @return the reason of an {@link MessageKind#EPOCH} message; null for another kind */
    public EpochReason getReason() {
        String reason = fields.get(FIELD_REASON);
        return reason == null ? null : EpochReason.fromLabel(reason).orElse(null);
    }

    /**
     * @return the path of the user of a failure, the digest of the path of the user of a grant, or the
     *         name of the user of a save; null otherwise
     */
    public String getUser() {
        return fields.get(FIELD_USER);
    }

    /** @return the revision of the settings of a save; null for another kind */
    public String getRevision() {
        return fields.get(FIELD_REVISION);
    }

    /** @return the elevations of an {@link MessageKind#ENDED} message, in their order; empty for another kind */
    public List<EndedElevation> getEnded() {
        String elevations = fields.get(FIELD_ELEVATIONS);
        return elevations == null ? List.of() : MessageFields.parseEnded(elevations);
    }

    /** @return the form that travels between the nodes, at most {@link #MAX_LENGTH} characters */
    public String encode() {
        return encoded;
    }

    private static String encode(MessageKind kind, String node, Map<String, String> fields) {
        StringBuilder text = new StringBuilder(PREFIX);
        append(text, FIELD_KIND, kind.label());
        append(text, FIELD_NODE, node);
        fields.forEach((key, value) -> append(text, key, value));
        return text.toString();
    }

    private static void append(StringBuilder text, String key, String value) {
        try {
            text.append(SEPARATOR).append(key).append('=').append(URLEncoder.encode(value, ENCODING));
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException("UTF-8 is not available", e);
        }
    }

    /**
     * Reads a message that another node sent.
     *
     * @param raw what the cluster delivered
     * @return the message
     * @throws MalformedMessageException when it is not a valid message of this module
     */
    public static ClusterMessage decode(Object raw) throws MalformedMessageException {
        if (!(raw instanceof String)) {
            throw new MalformedMessageException("NOT_TEXT");
        }
        String text = (String) raw;
        if (text.length() > MAX_LENGTH) {
            throw new MalformedMessageException("TOO_LONG");
        }
        String[] parts = SEPARATOR_PATTERN.split(text, -1);
        if (!PREFIX.equals(parts[0])) {
            throw new MalformedMessageException("NOT_A_SUDO_MESSAGE");
        }
        Map<String, String> fields = new TreeMap<>();
        for (int i = 1; i < parts.length; i++) {
            readField(parts[i], fields);
        }
        MessageKind kind = MessageKind.fromLabel(fields.remove(FIELD_KIND))
                .orElseThrow(() -> new MalformedMessageException("UNKNOWN_KIND"));
        String node = fields.remove(FIELD_NODE);
        try {
            return new ClusterMessage(kind, node, fields);
        } catch (IllegalArgumentException e) {
            throw new MalformedMessageException("BAD_FIELD");
        }
    }

    private static void readField(String part, Map<String, String> fields) throws MalformedMessageException {
        int equals = part.indexOf('=');
        if (equals <= 0) {
            throw new MalformedMessageException("BAD_FIELD");
        }
        String key = part.substring(0, equals);
        String value;
        try {
            value = URLDecoder.decode(part.substring(equals + 1), ENCODING);
        } catch (IllegalArgumentException | UnsupportedEncodingException e) {
            throw new MalformedMessageException("BAD_ENCODING");
        }
        if (fields.put(key, value) != null) {
            throw new MalformedMessageException("DUPLICATE_FIELD");
        }
    }
}
