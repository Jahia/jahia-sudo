package org.jahia.community.sudo.throttle;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Counts failed proofs per user, in memory, to slow down the guessing of a password or a code.
 * <p>
 * It only ever refuses an elevation. It never touches the account itself, so it cannot lock anybody
 * out of Jahia, root included. The window starts at the first failure and is not extended by later
 * ones. The counters live on one cluster node and disappear when the module restarts.
 * <p>
 * Keys are the paths of authenticated users, so the map cannot grow past the number of accounts
 * that failed a proof within one window.
 */
public final class AttemptLimiter {

    /** Size from which expired entries are removed when a failure is recorded. */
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
     * @return true if the key reached the maximum number of failures within its current window
     */
    public boolean isBlocked(String key, int maxFailures, long windowMillis) {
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
        return window.failures >= maxFailures;
    }

    /**
     * Records one failed proof for a key.
     */
    public void recordFailure(String key, long windowMillis) {
        if (key == null) {
            return;
        }
        long now = clock.getAsLong();
        if (windows.size() >= PURGE_THRESHOLD) {
            windows.values().removeIf(window -> window.isOver(now, windowMillis));
        }
        windows.compute(key, (k, window) -> window == null || window.isOver(now, windowMillis)
                ? new Window(now, 1)
                : new Window(window.startedAt, window.failures + 1));
    }

    /**
     * Forgets the failures of a key, after a proof was accepted.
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
        private final int failures;

        private Window(long startedAt, int failures) {
            this.startedAt = startedAt;
            this.failures = failures;
        }

        private boolean isOver(long now, long windowMillis) {
            return now - startedAt >= windowMillis;
        }
    }
}
