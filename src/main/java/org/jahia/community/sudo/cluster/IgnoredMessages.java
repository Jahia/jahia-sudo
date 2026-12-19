package org.jahia.community.sudo.cluster;

import org.jahia.community.sudo.audit.SudoAudit;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * Writes one audit warning about the messages of the cluster that the module ignores, at most once
 * a minute, with the number of the messages that it ignored meanwhile: a node that sends many bad
 * messages cannot fill the audit log. Thread-safe.
 */
final class IgnoredMessages {

    static final long WARNING_INTERVAL_MILLIS = 60_000L;
    /** The reasons that a warning counts one by one; the others count as OTHER. */
    static final int MAX_REASONS = 16;
    private static final String OTHER = "OTHER";

    private final LongSupplier clock;
    private final Map<String, Long> silencedByReason = new TreeMap<>();
    private long nextWarningAt = Long.MIN_VALUE;
    private long silenced;

    IgnoredMessages(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Counts an ignored message. At most one warning a minute: it names the reason of the message
     * that writes it, the count since the last warning and, when it counts more than one, the count
     * of each reason.
     *
     * @param reason a fixed code, never a part of the message
     */
    void ignored(String reason) {
        long count;
        String reasons;
        synchronized (this) {
            long now = clock.getAsLong();
            if (now < nextWarningAt) {
                silenced++;
                count(reason);
                return;
            }
            count = silenced + 1;
            reasons = count > 1 ? describe(reason) : null;
            silenced = 0;
            silencedByReason.clear();
            nextWarningAt = now + WARNING_INTERVAL_MILLIS;
        }
        if (reasons == null) {
            SudoAudit.warn("sudo: CLUSTER_MESSAGE_IGNORED reason={} count={}", reason, count);
        } else {
            SudoAudit.warn("sudo: CLUSTER_MESSAGE_IGNORED reason={} count={} reasons={}", reason, count, reasons);
        }
    }

    private void count(String reason) {
        String key = silencedByReason.containsKey(reason) || silencedByReason.size() < MAX_REASONS ? reason : OTHER;
        silencedByReason.merge(key, 1L, Long::sum);
    }

    /** @return the count of each reason, with the reason of the message that writes the warning */
    private String describe(String reason) {
        count(reason);
        StringBuilder out = new StringBuilder();
        silencedByReason.forEach((key, value) -> out.append(out.length() == 0 ? "" : ",").append(key).append(':')
                .append(value));
        return out.toString();
    }
}
