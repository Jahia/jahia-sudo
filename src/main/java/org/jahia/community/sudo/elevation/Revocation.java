package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.SudoAudit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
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

    Revocation(LongSupplier clock, RevocationStore store) {
        this.clock = clock;
        this.store = new AtomicReference<>(store);
    }

    /** Replaces where the state is kept; for tests. */
    void setStore(RevocationStore revocationStore) {
        store.set(revocationStore);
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
            Optional<RevocationStore.Kept> kept = current.read();
            if (kept.isEmpty()) {
                // A first start, a new node, or a data folder that was emptied: what was revoked
                // before is unknown, so every elevation granted before is ended.
                epoch.accumulateAndGet(clock.getAsLong(), Math::max);
                return Optional.empty();
            }
            epoch.accumulateAndGet(kept.get().getEpoch(), Math::max);
            revision.set(kept.get().getSettings());
            return Optional.of(kept.get().getSettings());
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
        long moved = epoch.updateAndGet(value -> Math.max(now, value + 1));
        revision.set(settings);
        keep();
        return moved;
    }

    /** Takes the epoch of another node, if it is higher and not too far in the future. */
    synchronized Merge merge(long other) {
        if (other > clock.getAsLong() + MAX_FUTURE_MILLIS) {
            return Merge.REFUSED;
        }
        if (other <= epoch.get()) {
            return Merge.KNOWN;
        }
        epoch.set(other);
        keep();
        return Merge.MOVED;
    }

    /** Keeps the revision of the settings that the node reads now, without a revocation. */
    synchronized void remember(String settings) {
        if (!settings.equals(revision.getAndSet(settings))) {
            keep();
        }
    }

    /**
     * A node that asks often gets one answer in each interval; each node has its own interval, so
     * that a node that asks often cannot keep this node from answering another one.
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
        nextSyncReplyAt.remove(node);
        nextSyncReplyAt.put(node, now + SYNC_REPLY_INTERVAL_MILLIS);
        while (nextSyncReplyAt.size() > MAX_NODES) {
            nextSyncReplyAt.remove(nextSyncReplyAt.keySet().iterator().next());
        }
        return true;
    }

    private void keep() {
        try {
            store.get().write(epoch.get(), revision.get());
        } catch (IOException | RuntimeException e) {
            failed("write", e);
        }
    }

    private static void failed(String operation, Exception e) {
        LOGGER.warn("The revocation state of the sudo module could not be {}", "read".equals(operation) ? "read"
                : "written", e);
        SudoAudit.warn("sudo: REVOCATION_STATE_FAILED operation={} reason={}", operation, e.getClass().getSimpleName());
    }
}
