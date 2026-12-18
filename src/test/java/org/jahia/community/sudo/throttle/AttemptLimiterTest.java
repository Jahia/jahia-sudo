package org.jahia.community.sudo.throttle;

import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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

    private void take(String key, int times) {
        for (int i = 0; i < times; i++) {
            limiter.tryAcquire(key, MAX, WINDOW);
        }
    }

    @Test
    public void aKeyWithNoAttemptIsNotBlocked() {
        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
    }

    @Test
    public void givesTheMaximumNumberOfAttemptsThenRefuses() {
        assertTrue(limiter.tryAcquire("/users/alice", MAX, WINDOW));
        assertTrue(limiter.tryAcquire("/users/alice", MAX, WINDOW));
        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));

        assertTrue(limiter.tryAcquire("/users/alice", MAX, WINDOW));

        assertTrue(limiter.isBlocked("/users/alice", MAX, WINDOW));
        assertFalse(limiter.tryAcquire("/users/alice", MAX, WINDOW));
    }

    @Test
    public void attemptsMadeAtTheSameTimeCannotPassTheLimit() throws Exception {
        // The attempt is counted before the proof is checked. Counting it after would let any
        // number of requests sent together through, because each would see a count of zero.
        int threads = 64;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger acquired = new AtomicInteger();
        try {
            for (int i = 0; i < threads; i++) {
                pool.execute(() -> {
                    try {
                        start.await();
                        if (limiter.tryAcquire("/users/alice", MAX, WINDOW)) {
                            acquired.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        assertEquals(MAX, acquired.get());
    }

    @Test
    public void countsEachKeySeparately() {
        take("/users/alice", MAX);

        assertTrue(limiter.isBlocked("/users/alice", MAX, WINDOW));
        assertFalse(limiter.isBlocked("/users/bob", MAX, WINDOW));
        assertTrue(limiter.tryAcquire("/users/bob", MAX, WINDOW));
    }

    @Test
    public void unblocksWhenTheWindowHasPassed() {
        take("/users/alice", MAX);

        now += WINDOW;

        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
    }

    @Test
    public void anAttemptAfterTheWindowStartsANewCount() {
        take("/users/alice", MAX);
        now += WINDOW;

        assertTrue(limiter.tryAcquire("/users/alice", MAX, WINDOW));

        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
    }

    @Test
    public void theWindowIsFixedFromTheFirstAttemptAndNotExtendedByLaterOnes() {
        take("/users/alice", 1);
        now += WINDOW - 1;
        take("/users/alice", 2);
        assertTrue(limiter.isBlocked("/users/alice", MAX, WINDOW));

        now += 1;

        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
    }

    @Test
    public void aRefusedAttemptDoesNotExtendTheBlock() {
        take("/users/alice", MAX);
        now += WINDOW - 1;
        assertFalse(limiter.tryAcquire("/users/alice", MAX, WINDOW));

        now += 1;

        assertTrue(limiter.tryAcquire("/users/alice", MAX, WINDOW));
    }

    @Test
    public void resetForgetsTheAttemptsOfAKey() {
        take("/users/alice", MAX);

        limiter.reset("/users/alice");

        assertFalse(limiter.isBlocked("/users/alice", MAX, WINDOW));
        assertEquals(0, limiter.size());
    }

    @Test
    public void dropsExpiredEntriesSoThatMemoryStaysBounded() {
        for (int i = 0; i < AttemptLimiter.PURGE_THRESHOLD + 10; i++) {
            limiter.tryAcquire("/users/u" + i, MAX, WINDOW);
        }

        now += WINDOW;
        limiter.tryAcquire("/users/late", MAX, WINDOW);

        assertEquals(1, limiter.size());
    }

    @Test
    public void aNullKeyGetsNoAttempt() {
        assertFalse(limiter.tryAcquire(null, MAX, WINDOW));
        limiter.reset(null);

        assertFalse(limiter.isBlocked(null, MAX, WINDOW));
        assertEquals(0, limiter.size());
    }

    @Test
    public void aFailureThatAnotherNodeCountedAddsToTheLimit() {
        limiter.recordFailure("alice", 3, WINDOW);
        limiter.recordFailure("alice", 3, WINDOW);

        assertTrue(limiter.tryAcquire("alice", 3, WINDOW));
        assertTrue(limiter.isBlocked("alice", 3, WINDOW));
    }

    @Test
    public void aFailureOfAnotherNodeIsNeverRefusedAndStopsAtTheLimit() {
        for (int i = 0; i < 50; i++) {
            limiter.recordFailure("alice", 3, WINDOW);
        }

        assertTrue(limiter.isBlocked("alice", 3, WINDOW));
        now += WINDOW;
        assertFalse("the window ends as for a local failure", limiter.isBlocked("alice", 3, WINDOW));
    }

    @Test
    public void theFailuresOfOtherNodesCannotFillTheMemory() {
        for (int i = 0; i < AttemptLimiter.MAX_KEYS + 10; i++) {
            limiter.recordFailure("/users/u" + i, 3, WINDOW);
        }

        assertEquals(AttemptLimiter.MAX_KEYS, limiter.size());
    }
}
