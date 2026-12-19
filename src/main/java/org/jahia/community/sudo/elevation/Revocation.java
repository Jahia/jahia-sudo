package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.throttle.RateBudget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * The revocation epoch of the node: every elevation granted under an older epoch is ended.
 * <p>
 * An elevation carries the epoch that its node knew when it granted it. A revocation, or a change
 * of the settings, moves the epoch forward, and the nodes of a cluster keep the highest epoch that
 * they hear of. So the epochs of the nodes meet whatever their clocks: an elevation is never
 * compared with the clock of another node. The epoch only ever grows. Thread-safe.
 */
final class Revocation {

    /** An epoch further in the future than this is not taken: it would hold the epoch there for that long. */
    static final long MAX_FUTURE_MILLIS = 86_400_000L;
    /** A node answers the question of a node that starts at most this often. */
    static final long SYNC_REPLY_INTERVAL_MILLIS = 10_000L;
    /** The epochs of other nodes are written at most once in this interval; the last one waits. */
    static final long MERGE_WRITE_INTERVAL_MILLIS = 1_000L;
    /** A node answers at most this many questions of nodes that start in a second, whoever asks. */
    static final int MAX_SYNC_REPLIES_PER_SECOND = 10;
    /** The nodes whose questions this node keeps track of. */
    static final int MAX_NODES = 64;

    private static final Logger LOGGER = LoggerFactory.getLogger(Revocation.class);

    /** What a merge did with an epoch of another node. */
    enum Merge {
        /** The epoch was higher: every elevation granted before it is ended. */
        MOVED,
        /** The node already knew this epoch or a higher one. */
        KNOWN,
        /** The epoch is too far in the future to be true. */
        REFUSED
    }

    private final LongSupplier clock;
    private final AtomicReference<RevocationStore> store;
    private final AtomicLong epoch = new AtomicLong();
    /** When this node may answer each node again; bounded, the oldest entry leaves first. */
    private final Map<String, Long> nextSyncReplyAt = new LinkedHashMap<>();
    private final AtomicReference<String> revision = new AtomicReference<>("");
    private final AtomicBoolean kept = new AtomicBoolean(true);
    /** The answers to nodes that start, whoever asks: a flood of questions costs a bounded number of messages. */
    private final RateBudget syncReplies;
    /** A merge waits for its write when the last write is less than a second old. */
    private long nextMergeWriteAt = Long.MIN_VALUE;
    private boolean pendingWrite;

    Revocation(LongSupplier clock, RevocationStore store) {
        this.clock = clock;
        this.store = new AtomicReference<>(store);
        this.syncReplies = new RateBudget(clock, MAX_SYNC_REPLIES_PER_SECOND, MERGE_WRITE_INTERVAL_MILLIS);
    }

    /** Replaces where the state is kept; for tests. */
    void setStore(RevocationStore revocationStore) {
        store.set(revocationStore);
    }

    /** @return true if the last change of the epoch is kept for the next start of the node */
    boolean isKept() {
        return kept.get();
    }

    long current() {
        return epoch.get();
    }

    /**
     * Reads what the node kept before it stopped. When nothing can be kept, or what was kept cannot
     * be read, the epoch moves to now: every elevation granted before is ended, as a doubt must.
     *
     * @return the revision of the settings that the node last read; empty when unknown
     */
    synchronized Optional<String> load() {
        RevocationStore current = store.get();
        if (!current.isEnabled()) {
            LOGGER.warn("Karaf names no data folder: a restart of the sudo module ends every elevation");
            epoch.accumulateAndGet(clock.getAsLong(), Math::max);
            return Optional.empty();
        }
        try {
            Optional<RevocationStore.Kept> stored = current.read();
            if (stored.isEmpty()) {
                // A first start, a new node, or a data folder that was emptied: what was revoked
                // before is unknown, so every elevation granted before is ended.
                epoch.accumulateAndGet(clock.getAsLong(), Math::max);
                return Optional.empty();
            }
            if (stored.get().getEpoch() > futureBound()) {
                // Such an epoch would hold every elevation granted until then as revoked, and a
                // clock or a file that is wrong must not do that: the file cannot be read.
                SudoAudit.warn("sudo: REVOCATION_STATE_FAILED operation=read reason=EPOCH_IN_THE_FUTURE");
                epoch.accumulateAndGet(clock.getAsLong(), Math::max);
                return Optional.empty();
            }
            epoch.accumulateAndGet(stored.get().getEpoch(), Math::max);
            revision.set(stored.get().getSettings());
            return Optional.of(stored.get().getSettings());
        } catch (IOException | RuntimeException e) {
            failed("read", e);
            epoch.accumulateAndGet(clock.getAsLong(), Math::max);
            return Optional.empty();
        }
    }

    /**
     * Moves the epoch forward: every elevation granted before is ended.
     *
     * @param settings the revision of the settings now
     * @return the new epoch
     */
    synchronized long advance(String settings) {
        long now = clock.getAsLong();
        long moved = epoch.updateAndGet(value -> Math.max(now, value == Long.MAX_VALUE ? value : value + 1));
        revision.set(settings);
        keep();
        return moved;
    }

    /** Takes the epoch of another node, if it is higher and not too far in the future. */
    synchronized Merge merge(long other) {
        if (other > futureBound()) {
            return Merge.REFUSED;
        }
        if (other <= epoch.get()) {
            return Merge.KNOWN;
        }
        epoch.set(other);
        // A node that sends many epochs must not cause as many writes: a write waits up to a second.
        long now = clock.getAsLong();
        if (now >= nextMergeWriteAt || now < nextMergeWriteAt - MERGE_WRITE_INTERVAL_MILLIS) {
            nextMergeWriteAt = now + MERGE_WRITE_INTERVAL_MILLIS;
            keep();
        } else {
            pendingWrite = true;
        }
        return Merge.MOVED;
    }

    /** Writes the epoch that a merge left to write, once its second is over. */
    synchronized void flush() {
        long now = clock.getAsLong();
        if (pendingWrite && now >= nextMergeWriteAt) {
            nextMergeWriteAt = now + MERGE_WRITE_INTERVAL_MILLIS;
            keep();
        }
    }

    /** Keeps the revision of the settings that the node reads now, without a revocation. */
    synchronized void remember(String settings) {
        if (!settings.equals(revision.getAndSet(settings))) {
            keep();
        }
    }

    /**
     * A node that asks often gets one answer in each interval; each node has its own interval, so
     * that a node that asks often cannot keep this node from answering another one. Whoever asks,
     * the node sends at most {@link #MAX_SYNC_REPLIES_PER_SECOND} answers in a second.
     *
     * @param node the node that asks
     * @return true if this node may answer it now
     */
    synchronized boolean claimSyncReply(String node) {
        long now = clock.getAsLong();
        Long next = nextSyncReplyAt.get(node);
        if (next != null && now < next) {
            return false;
        }
        if (!syncReplies.tryAcquire()) {
            return false;
        }
        nextSyncReplyAt.remove(node);
        nextSyncReplyAt.put(node, now + SYNC_REPLY_INTERVAL_MILLIS);
        while (nextSyncReplyAt.size() > MAX_NODES) {
            nextSyncReplyAt.remove(nextSyncReplyAt.keySet().iterator().next());
        }
        return true;
    }

    /** @return the latest epoch that this node takes: now and the bound, saturated */
    private long futureBound() {
        long now = clock.getAsLong();
        return now > Long.MAX_VALUE - MAX_FUTURE_MILLIS ? Long.MAX_VALUE : now + MAX_FUTURE_MILLIS;
    }

    /**
     * Writes the state. When the write fails, the old state is removed: a next start then finds no
     * state and ends every elevation, instead of reading an older epoch that would bring back the
     * elevations that this change ended.
     */
    private void keep() {
        RevocationStore current = store.get();
        pendingWrite = false;
        try {
            current.write(epoch.get(), revision.get());
            kept.set(true);
        } catch (IOException | RuntimeException e) {
            kept.set(false);
            boolean removed = current.remove();
            LOGGER.warn("The revocation state of the sudo module could not be written", e);
            SudoAudit.warn("sudo: REVOCATION_STATE_FAILED operation=write reason={} next-start={}",
                    e.getClass().getSimpleName(), removed ? "ends-every-elevation" : "may-miss-this-change");
        }
    }

    private static void failed(String operation, Exception e) {
        LOGGER.warn("The revocation state of the sudo module could not be {}", operation, e);
        SudoAudit.warn("sudo: REVOCATION_STATE_FAILED operation={} reason={}", operation, e.getClass().getSimpleName());
    }
}
