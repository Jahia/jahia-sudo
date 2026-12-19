package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.cluster.EndedElevation;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.throttle.RateBudget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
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
 * compared with the clock of another node. The epoch only ever grows.
 * <p>
 * The node also remembers the elevations that the module ended one by one before their expiry: a
 * drop, or an end for a reason that a later request could no longer see. A write of the HTTP
 * session that brings back such an elevation must not bring it back, so the node refuses it until
 * its expiry, plus a margin. The list is bounded. When it is full, the node does not forget an
 * ended elevation: it moves the epoch beyond every elevation of the list, which ends every
 * elevation. The list is kept in the same file as the epoch. Thread-safe.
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
    /** The elevations ended one by one that a node remembers. */
    static final int MAX_ENDED = 4096;
    /** How long after its expiry a node still refuses an ended elevation: a clock can move back a little. */
    static final long ENDED_MARGIN_MILLIS = ElevationService.CLOCK_TOLERANCE_MILLIS;
    /** A node remembers an ended elevation at most this long: the longest elevation, and two margins. */
    static final long MAX_ENDED_LIFE_MILLIS = SudoSettings.MAX_DURATION_SECONDS * 1_000L + 2 * ENDED_MARGIN_MILLIS;
    /** The list forgets what no longer matters at most this often, or at once when it is full. */
    static final long ENDED_PURGE_INTERVAL_MILLIS = 1_000L;
    private static final int FULL_LINES_PER_MINUTE = 10;
    private static final long MINUTE_MILLIS = 60_000L;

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

    /** What the node did with an elevation that the module ended one by one. */
    enum Remember {
        /** The node remembers it now. */
        ADDED,
        /** The node knew it, or it no longer matters: it expired, or the epoch of the node refuses it. */
        KNOWN,
        /** The list was full: the node ended every elevation instead, with a new epoch. */
        FULL,
        /** Its epoch is too far in the future to be true. */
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
    private final EndedElevations ended = new EndedElevations(MAX_ENDED);
    private long nextPurgeAt = Long.MIN_VALUE;
    /** Where the timer goes on in the list: each ended elevation is told in turn. */
    private int rotation;
    private final RateBudget fullLines;

    Revocation(LongSupplier clock, RevocationStore store) {
        this.clock = clock;
        this.fullLines = new RateBudget(clock, FULL_LINES_PER_MINUTE, MINUTE_MILLIS);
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
            restoreEnded(stored.get().getEnded());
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
        ended.forgetOutdated(now, moved);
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
        ended.forgetOutdated(clock.getAsLong(), other);
        keepSoon();
        return Merge.MOVED;
    }

    /**
     * Remembers an elevation that the module ended one by one, on this node or on another one.
     *
     * @param elevation the ended elevation
     * @param local     true for an end of this node, which is written at once; an end of another node
     *                  is written at most once a second, as an epoch of another node
     * @return what the node did with it
     */
    synchronized Remember rememberEnded(EndedElevation elevation, boolean local) {
        if (!local && elevation.getEpoch() > futureBound()) {
            return Remember.REFUSED;
        }
        long now = clock.getAsLong();
        purgeSoon(now);
        long forgetAt = forgetAt(elevation, now);
        if (ended.contains(elevation.getId()) || now >= forgetAt || elevation.getEpoch() < epoch.get()) {
            return Remember.KNOWN;
        }
        if (ended.isFull()) {
            endEveryElevationInsteadOfForgetting(elevation, forgetAt, now, local);
            return Remember.FULL;
        }
        ended.add(elevation, forgetAt);
        if (local) {
            keep();
        } else {
            keepSoon();
        }
        return Remember.ADDED;
    }

    /** @return true if the module ended this elevation one by one, and it still matters */
    synchronized boolean isEnded(String id) {
        return ended.isActive(id, clock.getAsLong(), epoch.get());
    }

    /** @return true the first time that an ended elevation comes back, so that it is audited once on a node */
    synchronized boolean claimEndedAudit(String id) {
        return ended.claimAudit(id);
    }

    /** @return the newest elevations ended one by one that still matter, at most this many, oldest first */
    synchronized List<EndedElevation> recentlyEnded(int max) {
        ended.forgetOutdated(clock.getAsLong(), epoch.get());
        return new ArrayList<>(ended.newest(max));
    }

    /** @return the number of elevations ended one by one that still matter */
    synchronized int endedCount() {
        ended.forgetOutdated(clock.getAsLong(), epoch.get());
        return ended.size();
    }

    /**
     * @return the next elevations ended one by one that still matter, at most this many: the calls go
     *         through the whole list in turn, and start again at its beginning
     */
    synchronized List<EndedElevation> nextEndedInTurn(int max) {
        ended.forgetOutdated(clock.getAsLong(), epoch.get());
        List<EndedElevation> all = ended.all();
        if (rotation >= all.size()) {
            rotation = 0;
        }
        int to = Math.min(all.size(), rotation + max);
        List<EndedElevation> window = new ArrayList<>(all.subList(rotation, to));
        rotation = to;
        return window;
    }

    /** Forgets what no longer matters, once a second at most: each request asks the list. */
    private void purgeSoon(long now) {
        if (ended.isFull() || now >= nextPurgeAt || now < nextPurgeAt - ENDED_PURGE_INTERVAL_MILLIS) {
            ended.forgetOutdated(now, epoch.get());
            nextPurgeAt = now + ENDED_PURGE_INTERVAL_MILLIS;
        }
    }

    /**
     * The list is full: the epoch moves beyond the epoch of every elevation of the list, so that
     * every elevation that it names stays refused, and the list starts again with this elevation
     * only. The epoch stays within what the other nodes accept. An elevation whose epoch reaches
     * this bound came from a wrong clock or a false message: the new epoch refuses every elevation
     * granted until then anyway.
     */
    private void endEveryElevationInsteadOfForgetting(EndedElevation elevation, long forgetAt, long now,
            boolean local) {
        long floor = Math.max(ended.highestEpoch(), elevation.getEpoch());
        long above = floor == Long.MAX_VALUE ? floor : floor + 1;
        long bound = futureBound();
        epoch.updateAndGet(value -> Math.max(value,
                Math.min(bound, Math.max(Math.max(now, above), value == Long.MAX_VALUE ? value : value + 1))));
        ended.clear();
        if (elevation.getEpoch() >= epoch.get()) {
            ended.add(elevation, forgetAt);
        }
        if (local) {
            keep();
        } else {
            keepSoon();
        }
        long silenced = fullLines.admit();
        if (silenced != RateBudget.REFUSED) {
            LOGGER.warn("The list of the elevations ended one by one is full ({}): every elevation is ended", MAX_ENDED);
            SudoAudit.warn("sudo: ENDED_LIST_FULL size={} every elevation is ended instead of forgetting an ended one{}",
                    MAX_ENDED, silenced > 0 ? " silenced=" + silenced : "");
        }
    }

    /** @return when the node forgets an ended elevation: after its expiry and a margin, and never later than the longest elevation */
    private static long forgetAt(EndedElevation elevation, long now) {
        return Math.min(saturatedAdd(elevation.getExpiresAt(), ENDED_MARGIN_MILLIS), saturatedAdd(now, MAX_ENDED_LIFE_MILLIS));
    }

    private static long saturatedAdd(long value, long add) {
        return value > Long.MAX_VALUE - add ? Long.MAX_VALUE : value + add;
    }

    /** Takes back the ended elevations of the file, the latest expiry last, without those that no longer matter. */
    private void restoreEnded(List<EndedElevation> kept) {
        long now = clock.getAsLong();
        List<EndedElevation> sorted = new ArrayList<>(kept);
        sorted.sort(Comparator.comparingLong(EndedElevation::getExpiresAt));
        for (EndedElevation elevation : sorted) {
            long forgetAt = forgetAt(elevation, now);
            if (now < forgetAt && elevation.getEpoch() >= epoch.get() && !ended.isFull()) {
                ended.add(elevation, forgetAt);
            }
        }
    }

    /** A write that the messages of other nodes cause waits up to a second: many messages cause few writes. */
    private void keepSoon() {
        long now = clock.getAsLong();
        if (now >= nextMergeWriteAt || now < nextMergeWriteAt - MERGE_WRITE_INTERVAL_MILLIS) {
            nextMergeWriteAt = now + MERGE_WRITE_INTERVAL_MILLIS;
            keep();
        } else {
            pendingWrite = true;
        }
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
            current.write(epoch.get(), revision.get(), ended.all());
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
