package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.AuditList;
import org.jahia.community.sudo.audit.Silenced;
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
import java.util.OptionalLong;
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
 * elevation. The list is kept in the same file as the epoch.
 * <p>
 * It also counts the grants of each real user, on every node, for the budget of grants: a user
 * cannot fill the list alone by ending its elevations again and again. A revocation of every
 * elevation gives each user its budget back: the list then holds no end of an elevation granted
 * before it. A change of the settings and a full list keep the budgets.
 * <p>
 * No file is written under the lock that the requests take: a request that reads the state never
 * waits for a write. A change that ends every elevation is written before the caller goes on; an end
 * one by one, an epoch of another node and a grant are written by another thread, at most once a
 * second. Thread-safe.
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
    /** The grants of a user in the window of the budget: a few elevations in a few minutes never reach it. */
    static final int MAX_GRANTS = 10;
    /** The users whose grants the node counts; the user whose last grant is the oldest leaves first. */
    static final int MAX_GRANT_USERS = MAX_ENDED;
    /** The users that the audit of a full list names, with the most grants first. */
    private static final int LARGEST_IN_THE_AUDIT = 3;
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

    /** Runs a write of the state on another thread, after a delay. */
    @FunctionalInterface
    interface WriteScheduler {
        /** Writes in the thread that changes the state when the write is due now; for tests. */
        WriteScheduler INLINE = (write, delayMillis) -> {
            if (delayMillis <= 0L) {
                write.run();
            }
        };

        void schedule(Runnable write, long delayMillis);
    }

    private final LongSupplier clock;
    private final AtomicReference<RevocationStore> store;
    private final AtomicReference<WriteScheduler> scheduler;
    /** Taken before the lock of the state, never under it: one write at a time, outside that lock. */
    private final Object writeLock = new Object();
    /** The changes of the state: guarded by this. */
    private long changes;
    /** The changes that the last write took: guarded by {@link #writeLock}. */
    private long writtenChanges;
    private boolean writeScheduled;
    private final GrantLedger grants = new GrantLedger(MAX_GRANT_USERS, MAX_GRANTS, MAX_ENDED_LIFE_MILLIS);
    private final AtomicLong epoch = new AtomicLong();
    /** When this node may answer each node again; bounded, the oldest entry leaves first. */
    private final Map<String, Long> nextSyncReplyAt = new LinkedHashMap<>();
    private final AtomicReference<String> revision = new AtomicReference<>("");
    private final AtomicBoolean kept = new AtomicBoolean(true);
    /** The answers to nodes that start, whoever asks: a flood of questions costs a bounded number of messages. */
    private final RateBudget syncReplies;
    /** A change waits for its write when the last write is less than a second old. */
    private long nextMergeWriteAt = Long.MIN_VALUE;
    /** A change that the writer of the state has not written yet: guarded by this. */
    private boolean pendingWrite;
    private final EndedElevations ended = new EndedElevations(MAX_ENDED);
    private long nextPurgeAt = Long.MIN_VALUE;
    /** Where the timer goes on in the list: each ended elevation is told in turn. */
    private int rotation;
    private final RateBudget fullLines;

    Revocation(LongSupplier clock, RevocationStore store) {
        this(clock, store, WriteScheduler.INLINE);
    }

    Revocation(LongSupplier clock, RevocationStore store, WriteScheduler writes) {
        this.clock = clock;
        this.scheduler = new AtomicReference<>(writes);
        this.fullLines = new RateBudget(clock, FULL_LINES_PER_MINUTE, MINUTE_MILLIS);
        this.store = new AtomicReference<>(store);
        this.syncReplies = new RateBudget(clock, MAX_SYNC_REPLIES_PER_SECOND, MERGE_WRITE_INTERVAL_MILLIS);
    }

    /** Replaces where the state is kept; for tests. */
    void setStore(RevocationStore revocationStore) {
        store.set(revocationStore);
    }

    /** Replaces what runs the delayed writes: the module gives its own thread. */
    void setScheduler(WriteScheduler writes) {
        scheduler.set(writes);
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
            grants.restore(stored.get().getGrants(), clock.getAsLong());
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
    long advance(String settings) {
        return advance(settings, false);
    }

    /**
     * Revokes every elevation: moves the epoch forward, as {@link #advance(String)} does, and gives
     * each user its budget of grants back.
     *
     * @param settings the revision of the settings now
     * @return the new epoch
     */
    long revoke(String settings) {
        return advance(settings, true);
    }

    private long advance(String settings, boolean clearsBudgets) {
        long moved;
        synchronized (this) {
            long now = clock.getAsLong();
            moved = epoch.updateAndGet(value -> Math.max(now, value == Long.MAX_VALUE ? value : value + 1));
            revision.set(settings);
            ended.forgetOutdated(now, moved);
            if (clearsBudgets) {
                grants.clear();
            }
            changes++;
        }
        // Written before the caller goes on, but outside the lock: the requests do not wait for it.
        writeNow();
        return moved;
    }

    /** Takes the epoch of another node, if it is higher and not too far in the future. */
    Merge merge(long other) {
        return merge(other, false);
    }

    /**
     * Takes the epoch of another node, if it is higher and not too far in the future.
     *
     * @param revocation true for the epoch of a revocation of every elevation: when it moves the
     *                   epoch of this node, each user gets its budget of grants back
     */
    Merge merge(long other, boolean revocation) {
        synchronized (this) {
            if (other > futureBound()) {
                return Merge.REFUSED;
            }
            if (other <= epoch.get()) {
                return Merge.KNOWN;
            }
            epoch.set(other);
            ended.forgetOutdated(clock.getAsLong(), other);
            if (revocation) {
                grants.clear();
            }
            keepSoon();
        }
        scheduleTheWrite();
        return Merge.MOVED;
    }

    /**
     * Remembers an elevation that the module ended one by one, on this node or on another one.
     *
     * @param elevation the ended elevation
     * @param local     true for an end of this node; an end of another node with an epoch too far in
     *                  the future is refused. Both are written by the writer of the state, at most
     *                  once a second
     * @return what the node did with it
     */
    Remember rememberEnded(EndedElevation elevation, boolean local) {
        Remember outcome;
        synchronized (this) {
            outcome = remember(elevation, local);
        }
        scheduleTheWrite();
        return outcome;
    }

    private Remember remember(EndedElevation elevation, boolean local) {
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
            endEveryElevationInsteadOfForgetting(elevation, forgetAt, now);
            return Remember.FULL;
        }
        ended.add(elevation, forgetAt);
        keepSoon();
        return Remember.ADDED;
    }

    /**
     * Takes a grant of the budget of the user: at most {@link #MAX_GRANTS} grants in the window, on
     * every node that heard of them. The node that grants tells the others after the proof, so a
     * user who elevates on several nodes at the same instant gets up to that many on each node.
     *
     * @param userPath     the path of the real user
     * @param windowMillis the window of the budget: the duration of an elevation and two margins of the clock
     * @return the instant of the grant, to give it back if the elevation does not happen; empty when
     *         the budget of the user is spent
     */
    OptionalLong reserveGrant(String userPath, long windowMillis) {
        OptionalLong reserved;
        synchronized (this) {
            reserved = grants.reserve(userPath, clock.getAsLong(), windowMillis);
            if (reserved.isPresent()) {
                keepSoon();
            }
        }
        scheduleTheWrite();
        return reserved;
    }

    /** Gives back a grant of the budget: the proof failed, or the session ended meanwhile. */
    void cancelGrant(String userPath, long at) {
        synchronized (this) {
            grants.cancel(userPath, at);
            keepSoon();
        }
        scheduleTheWrite();
    }

    /** Counts a grant that another node made, for a user named by the digest of its path, which a message checked. */
    void recordGrant(String userDigest) {
        synchronized (this) {
            grants.countRemote(userDigest, clock.getAsLong());
            keepSoon();
        }
        scheduleTheWrite();
    }

    /** @return the number of grants of each user in the window, by the digest of its path */
    synchronized Map<String, Integer> grantCounts(long windowMillis) {
        return grants.counts(clock.getAsLong() - windowMillis);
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
    private void endEveryElevationInsteadOfForgetting(EndedElevation elevation, long forgetAt, long now) {
        long floor = Math.max(ended.highestEpoch(), elevation.getEpoch());
        long above = floor == Long.MAX_VALUE ? floor : floor + 1;
        long bound = futureBound();
        epoch.updateAndGet(value -> Math.max(value,
                Math.min(bound, Math.max(Math.max(now, above), value == Long.MAX_VALUE ? value : value + 1))));
        ended.clear();
        if (elevation.getEpoch() >= epoch.get()) {
            ended.add(elevation, forgetAt);
        }
        keepSoon();
        long silenced = fullLines.admit();
        if (silenced != RateBudget.REFUSED) {
            LOGGER.warn("The list of the elevations ended one by one is full ({}): every elevation is ended", MAX_ENDED);
            auditListFull(now, silenced);
        }
    }

    private void auditListFull(long now, long silenced) {
        AuditList largest = largestGrants(now);
        String line = "sudo: ENDED_LIST_FULL size={} every elevation is ended instead of forgetting an ended one";
        if (largest == null) {
            SudoAudit.warn(Silenced.format(line, silenced), Silenced.values(silenced, MAX_ENDED));
        } else {
            SudoAudit.warn(Silenced.format(line + " largest-grants={}", silenced),
                    Silenced.values(silenced, MAX_ENDED, largest));
        }
    }

    /**
     * @return the users with the most grants that an ended elevation of the list can come from, as
     *         "path:count" items; an item that does not fit whole is counted in "(+N more)", never cut. Null when none.
     */
    private AuditList largestGrants(long now) {
        List<Map.Entry<String, Integer>> largest = grants.largest(now - MAX_ENDED_LIFE_MILLIS, LARGEST_IN_THE_AUDIT);
        if (largest.isEmpty()) {
            return null;
        }
        List<String> items = new ArrayList<>(largest.size());
        largest.forEach(entry -> items.add(entry.getKey() + ':' + entry.getValue()));
        return SudoAudit.list(items);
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

    /** A change for the writer of the state: guarded by this. The caller schedules the write once it left the lock. */
    private void keepSoon() {
        changes++;
        pendingWrite = true;
    }

    /** @return true when the last write is a second old: guarded by this */
    private boolean isWriteDue(long now) {
        return now >= nextMergeWriteAt || now < nextMergeWriteAt - MERGE_WRITE_INTERVAL_MILLIS;
    }

    /**
     * Asks the writer of the state to write what waits: at once when the last write is a second old,
     * at the end of that second otherwise. Many changes in a second cause one write. Never under the
     * lock of the state.
     */
    private void scheduleTheWrite() {
        long delay;
        synchronized (this) {
            if (!pendingWrite || writeScheduled) {
                return;
            }
            writeScheduled = true;
            long now = clock.getAsLong();
            delay = isWriteDue(now) ? 0L : nextMergeWriteAt - now;
        }
        scheduler.get().schedule(this::writeScheduled, delay);
    }

    /** The write that the writer of the state runs. */
    private void writeScheduled() {
        synchronized (this) {
            writeScheduled = false;
            if (!pendingWrite) {
                return;
            }
            nextMergeWriteAt = clock.getAsLong() + MERGE_WRITE_INTERVAL_MILLIS;
        }
        writeNow();
    }

    /** Writes what waits for its write, once its second is over: the timer of the node calls it. */
    void flush() {
        synchronized (this) {
            long now = clock.getAsLong();
            if (!pendingWrite || !isWriteDue(now)) {
                return;
            }
            nextMergeWriteAt = now + MERGE_WRITE_INTERVAL_MILLIS;
            writeScheduled = false;
        }
        writeNow();
    }

    /** Writes what waits for its write at once: the module stops. */
    void writeWhatWaits() {
        synchronized (this) {
            if (!pendingWrite) {
                return;
            }
        }
        writeNow();
    }

    /** Keeps the revision of the settings that the node reads now, without a revocation. */
    void remember(String settings) {
        synchronized (this) {
            if (settings.equals(revision.getAndSet(settings))) {
                return;
            }
            changes++;
        }
        writeNow();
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
     * Writes the newest state, outside the lock of the state: a request that reads it never waits
     * for the file. One write at a time; a write that comes after a newer one writes nothing. When
     * the write fails, the old state is removed: a next start then finds no state and ends every
     * elevation, instead of reading an older epoch that would bring back the elevations that this
     * change ended.
     */
    private void writeNow() {
        synchronized (writeLock) {
            RevocationStore.Kept state;
            long taken;
            synchronized (this) {
                if (changes == writtenChanges) {
                    return;
                }
                taken = changes;
                pendingWrite = false;
                long now = clock.getAsLong();
                state = new RevocationStore.Kept(epoch.get(), revision.get(), ended.all(), grants.all(now));
            }
            writtenChanges = taken;
            RevocationStore current = store.get();
            try {
                current.write(state);
                kept.set(true);
            } catch (IOException | RuntimeException e) {
                kept.set(false);
                boolean removed = current.remove();
                LOGGER.warn("The revocation state of the sudo module could not be written", e);
                SudoAudit.warn("sudo: REVOCATION_STATE_FAILED operation=write reason={} next-start={}",
                        e.getClass().getSimpleName(), removed ? "ends-every-elevation" : "may-miss-this-change");
            }
        }
    }

    private static void failed(String operation, Exception e) {
        LOGGER.warn("The revocation state of the sudo module could not be {}", operation, e);
        SudoAudit.warn("sudo: REVOCATION_STATE_FAILED operation={} reason={}", operation, e.getClass().getSimpleName());
    }
}
