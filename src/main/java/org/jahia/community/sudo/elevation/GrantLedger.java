package org.jahia.community.sudo.elevation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.TreeMap;

/**
 * The recent grants of each real user, on this node and on the nodes that told it, for the budget
 * of grants of a user. Each user holds at most {@code maxGrants} instants, and the ledger at most
 * {@code maxUsers} users: when it is full, the user whose last grant is the oldest leaves first.
 * An instant older than {@code keptMillis} no longer counts and leaves. Not thread-safe: the
 * revocation state guards it.
 */
final class GrantLedger {

    private final int maxUsers;
    private final int maxGrants;
    private final long keptMillis;
    private final Map<String, Deque<Long>> grants = new HashMap<>();

    GrantLedger(int maxUsers, int maxGrants, long keptMillis) {
        this.maxUsers = maxUsers;
        this.maxGrants = maxGrants;
        this.keptMillis = keptMillis;
    }

    /**
     * Takes a grant of the budget of the user, if the user has fewer than {@code maxGrants} grants
     * in the window.
     *
     * @return the instant of the grant, to give it back if the elevation does not happen; empty when
     *         the budget of the user is spent
     */
    OptionalLong reserve(String user, long now, long windowMillis) {
        Deque<Long> times = grants.get(user);
        if (times != null) {
            forgetOutdated(times, now);
            long since = now - windowMillis;
            if (times.stream().filter(at -> at > since).count() >= maxGrants) {
                return OptionalLong.empty();
            }
        }
        add(user, now);
        return OptionalLong.of(now);
    }

    /** Counts a grant that another node made: the user keeps at most {@code maxGrants} instants. */
    void countRemote(String user, long now) {
        add(user, now);
    }

    /** Gives back a grant that did not happen. */
    void cancel(String user, long at) {
        Deque<Long> times = grants.get(user);
        if (times != null && times.removeLastOccurrence(at) && times.isEmpty()) {
            grants.remove(user);
        }
    }

    /** @return the number of grants of each user since this instant, for the users that have one */
    Map<String, Integer> counts(long since) {
        Map<String, Integer> counts = new TreeMap<>();
        grants.forEach((user, times) -> {
            int count = (int) times.stream().filter(at -> at > since).count();
            if (count > 0) {
                counts.put(user, count);
            }
        });
        return counts;
    }

    /** @return the users with the most grants since this instant, most first, at most this many */
    List<Map.Entry<String, Integer>> largest(long since, int max) {
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts(since).entrySet());
        sorted.sort(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey()));
        return sorted.subList(0, Math.min(max, sorted.size()));
    }

    /** @return a copy of the grants that still count, for the file of the state */
    Map<String, List<Long>> all(long now) {
        Map<String, List<Long>> copy = new LinkedHashMap<>();
        long since = now - keptMillis;
        grants.forEach((user, times) -> {
            List<Long> kept = new ArrayList<>();
            times.forEach(at -> {
                if (at > since) {
                    kept.add(at);
                }
            });
            if (!kept.isEmpty()) {
                copy.put(user, kept);
            }
        });
        return copy;
    }

    /** Takes back the grants of the file; an instant in the future of the clock counts as now. */
    void restore(Map<String, List<Long>> kept, long now) {
        kept.forEach((user, times) -> times.stream().sorted()
                .forEach(at -> add(user, Math.min(at, now), now)));
    }

    private void add(String user, long at) {
        add(user, at, at);
    }

    private void add(String user, long at, long now) {
        if (at <= now - keptMillis) {
            return;
        }
        Deque<Long> times = grants.get(user);
        if (times == null) {
            makeRoom(now);
            times = new ArrayDeque<>();
            grants.put(user, times);
        }
        times.addLast(at);
        while (times.size() > maxGrants) {
            times.removeFirst();
        }
    }

    /** Forgets the users with no grant that still counts, then the user whose last grant is the oldest. */
    private void makeRoom(long now) {
        if (grants.size() < maxUsers) {
            return;
        }
        Iterator<Deque<Long>> users = grants.values().iterator();
        while (users.hasNext()) {
            Deque<Long> times = users.next();
            forgetOutdated(times, now);
            if (times.isEmpty()) {
                users.remove();
            }
        }
        while (grants.size() >= maxUsers) {
            String stalest = grants.entrySet().stream()
                    .min(Comparator.comparingLong(entry -> entry.getValue().peekLast())).map(Map.Entry::getKey)
                    .orElseThrow();
            grants.remove(stalest);
        }
    }

    private void forgetOutdated(Deque<Long> times, long now) {
        long since = now - keptMillis;
        times.removeIf(at -> at <= since);
    }
}
