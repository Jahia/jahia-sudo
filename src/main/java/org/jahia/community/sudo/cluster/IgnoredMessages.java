package org.jahia.community.sudo.cluster;

import org.jahia.community.sudo.audit.SudoAudit;

import java.util.function.LongSupplier;

/**
 * Writes one audit warning about the messages of the cluster that the module ignores, at most once
 * a minute, with the number of the messages that it ignored meanwhile: a node that sends many bad
 * messages cannot fill the audit log. Thread-safe.
 */
final class IgnoredMessages {

    static final long WARNING_INTERVAL_MILLIS = 60_000L;

    private final LongSupplier clock;
    private long nextWarningAt = Long.MIN_VALUE;
    private long silenced;

    IgnoredMessages(LongSupplier clock) {
        this.clock = clock;
    }

    /** @param reason a fixed code, never a part of the message */
    void ignored(String reason) {
        long count;
        synchronized (this) {
            long now = clock.getAsLong();
            if (now < nextWarningAt) {
                silenced++;
                return;
            }
            count = silenced + 1;
            silenced = 0;
            nextWarningAt = now + WARNING_INTERVAL_MILLIS;
        }
        SudoAudit.warn("sudo: CLUSTER_MESSAGE_IGNORED reason={} count={}", reason, count);
    }
}
