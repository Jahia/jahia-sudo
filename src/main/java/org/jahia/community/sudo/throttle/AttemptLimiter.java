package org.jahia.community.sudo.throttle;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Limits the proofs that a user may try, in memory, to slow down the guessing of a password or a
 * code.
 * <p>
 * An attempt is counted before its proof is checked, and the count is cleared when a proof is
 * accepted. Counting only after a wrong proof would not hold: requests sent at the same time would
 * all see the count of before, and all be checked.
 * <p>
 * It only ever refuses an elevation. It never touches the account itself, so it cannot lock anybody
 * out of Jahia, root included. The window starts at the first attempt and is not extended by later
 * ones. The counters live on one cluster node and disappear when the module restarts.
 * <p>
 * Keys are the paths of authenticated users, so the map cannot grow past the number of accounts
 * that tried a proof within one window.
 */
public final class AttemptLimiter {

    /** Size from which expired entries are removed when an attempt is counted. */
    static final int PURGE_THRESHOLD = 1000;

    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    /**
     * @param clock gives the current time in milliseconds
     */
    public AttemptLimiter(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * @return true if the key used all its attempts within its current window
     */
    public boolean isBlocked(String key, int maxAttempts, long windowMillis) {
        if (key == null) {
            return false;
        }
        Window window = windows.get(key);
        if (window == null) {
            return false;
        }
        if (window.isOver(clock.getAsLong(), windowMillis)) {
            windows.remove(key, window);
            return false;
        }
        return window.attempts >= maxAttempts;
    }

    /**
     * Takes one attempt for a key, if one is left in its current window. The check and the count
     * are one atomic step, so that attempts made at the same time cannot pass the limit together.
     *
     * @return true if the attempt may go on; false if the key used all its attempts, or is null
     */
    public boolean tryAcquire(String key, int maxAttempts, long windowMillis) {
        if (key == null) {
            return false;
        }
        long now = clock.getAsLong();
        if (windows.size() >= PURGE_THRESHOLD) {
            windows.values().removeIf(window -> window.isOver(now, windowMillis));
        }
        Window taken = windows.compute(key, (k, window) -> {
            if (window == null || window.isOver(now, windowMillis)) {
                return new Window(now, 1);
            }
            // A refused attempt leaves the window as it is: the same object tells the caller so.
            return window.attempts >= maxAttempts ? window.refused() : new Window(window.startedAt, window.attempts + 1);
        });
        return !taken.refusedLast;
    }

    /**
     * Forgets the attempts of a key, after a proof was accepted.
     */
    public void reset(String key) {
        if (key != null) {
            windows.remove(key);
        }
    }

    /** @return the number of keys that are tracked */
    public int size() {
        return windows.size();
    }

    private static final class Window {
        private final long startedAt;
        private final int attempts;
        /** True if the last call found no attempt left; it does not change the count. */
        private final boolean refusedLast;

        private Window(long startedAt, int attempts) {
            this(startedAt, attempts, false);
        }

        private Window(long startedAt, int attempts, boolean refusedLast) {
            this.startedAt = startedAt;
            this.attempts = attempts;
            this.refusedLast = refusedLast;
        }

        private Window refused() {
            return refusedLast ? this : new Window(startedAt, attempts, true);
        }

        private boolean isOver(long now, long windowMillis) {
            return now - startedAt >= windowMillis;
        }
    }
}
