package org.jahia.community.sudo.throttle;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AttemptLimiterTest {

    private static final long WINDOW = 60_000L;
    private static final int MAX = 3;

    private long now;
    private AttemptLimiter limiter;

    @Before
    public void setUp() {
        now = 1_000_000L;
        limiter = new AttemptLimiter(() -> now);
    }

    @Test
    public void aKeyWithNoFailureIsNotBlocked() {
        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
    }

    @Test
    public void blocksOnceTheMaximumNumberOfFailuresIsReached() {
        limiter.recordFailure("/users/alice", WINDOW);
        limiter.recordFailure("/users/alice", WINDOW);
        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));

        limiter.recordFailure("/users/alice", WINDOW);

        assertTrue(limiter.isBlocked("/users/alice", MAX, WINDOW));
    }

    @Test
    public void countsEachKeySeparately() {
        for (int i = 0; i < MAX; i++) {
            limiter.recordFailure("/users/alice", WINDOW);
        }

        assertTrue(limiter.isBlocked("/users/alice", MAX, WINDOW));
        assertFalse(limiter.isBlocked("/users/bob", MAX, WINDOW));
    }

    @Test
    public void unblocksWhenTheWindowHasPassed() {
        for (int i = 0; i < MAX; i++) {
            limiter.recordFailure("/users/alice", WINDOW);
        }

        now += WINDOW;

        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
    }

    @Test
    public void aFailureAfterTheWindowStartsANewCount() {
        for (int i = 0; i < MAX; i++) {
            limiter.recordFailure("/users/alice", WINDOW);
        }
        now += WINDOW;

        limiter.recordFailure("/users/alice", WINDOW);

        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
    }

    @Test
    public void theWindowIsFixedFromTheFirstFailureAndNotExtendedByLaterOnes() {
        limiter.recordFailure("/users/alice", WINDOW);
        now += WINDOW - 1;
        limiter.recordFailure("/users/alice", WINDOW);
        limiter.recordFailure("/users/alice", WINDOW);
        assertTrue(limiter.isBlocked("/users/alice", MAX, WINDOW));

        now += 1;

        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
    }

    @Test
    public void resetForgetsTheFailuresOfAKey() {
        for (int i = 0; i < MAX; i++) {
            limiter.recordFailure("/users/alice", WINDOW);
        }

        limiter.reset("/users/alice");

        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
        assertEquals(0, limiter.size());
    }

    @Test
    public void dropsExpiredEntriesSoThatMemoryStaysBounded() {
        for (int i = 0; i < AttemptLimiter.PURGE_THRESHOLD + 10; i++) {
            limiter.recordFailure("/users/u" + i, WINDOW);
        }
        now += WINDOW;

        limiter.recordFailure("/users/late", WINDOW);

        assertEquals(1, limiter.size());
    }

    @Test
    public void ignoresANullKey() {
        limiter.recordFailure(null, WINDOW);
        limiter.reset(null);

        assertFalse(limiter.isBlocked(null, MAX, WINDOW));
        assertEquals(0, limiter.size());
    }
}
