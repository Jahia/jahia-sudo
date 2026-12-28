package org.jahia.community.sudo.throttle;

import java.util.function.LongSupplier;

/**
 * At most a number of events in each interval of time, counted in fixed intervals: what a message
 * of another node may cost this node, in audit lines, in writes or in answers. Thread-safe.
 */
public final class RateBudget {

    /** What {@link #admit()} returns for an event that the budget refuses. */
    public static final long REFUSED = -1L;

    private final LongSupplier clock;
    private final int limit;
    private final long intervalMillis;
    private long intervalStart = Long.MIN_VALUE;
    private int used;
    private long silenced;

    /**
     * @param clock          the clock, in milliseconds
     * @param limit          the events allowed in each interval
     * @param intervalMillis the length of an interval
     */
    public RateBudget(LongSupplier clock, int limit, long intervalMillis) {
        this.clock = clock;
        this.limit = limit;
        this.intervalMillis = intervalMillis;
    }

    /**
     * @return {@link #REFUSED} when the budget of this interval is spent; otherwise the number of
     *         events that the budget refused since the last event that it allowed
     */
    public synchronized long admit() {
        long now = clock.getAsLong();
        if (intervalStart == Long.MIN_VALUE || now - intervalStart >= intervalMillis || now < intervalStart) {
            intervalStart = now;
            used = 0;
        }
        if (used >= limit) {
            silenced++;
            return REFUSED;
        }
        used++;
        long before = silenced;
        silenced = 0;
        return before;
    }

    /** Adds events that another limit left out, so that the next allowed event counts them too. */
    public synchronized void addSilenced(long events) {
        silenced += events;
    }

    /** @return true if the event fits in the budget */
    public boolean tryAcquire() {
        return admit() != REFUSED;
    }
}
