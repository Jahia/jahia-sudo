package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.SafeText;
import org.jahia.community.sudo.audit.SudoAudit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The recent grants of each real user, on this node and on the nodes that told it, for the budget
 * of grants of a user. A user is named by the SHA-256 digest of its path, in hexadecimal: the file
 * and a message can carry any path that way, whatever its length and its characters. The ledger
 * keeps the path of a user that this node granted, cleaned and cut, for the audit only.
 * <p>
 * Each user holds at most {@code maxGrants} instants, and the ledger at most {@code maxUsers}
 * users: when it is full, the user whose last grant came first leaves. The users are kept in the
 * order of their last grant, so that this costs the same whatever the number of users. An instant
 * older than {@code keptMillis} no longer counts and leaves. Not thread-safe: the revocation state
 * guards it.
 */
final class GrantLedger {

    /** The longest part of a path that the ledger keeps for the audit, in characters. */
    static final int MAX_LABEL_LENGTH = 200;
    /** A label that leaves characters out ends with "(+N)", and N has at most this many digits. */
    private static final Pattern CUT_MARKER = Pattern.compile("\\(\\+\\d{1,10}\\)$");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final int NIBBLE_BITS = 4;
    private static final int NIBBLE_MASK = 0x0F;
    /** The characters of a digest that the audit shows for a user that this node never granted. */
    private static final int SHOWN_DIGEST_LENGTH = 16;

    private final int maxUsers;
    private final int maxGrants;
    private final long keptMillis;
    /** In the order of the last grant of each user: the first one leaves first. */
    private final Map<String, Grants> grants = new LinkedHashMap<>();

    GrantLedger(int maxUsers, int maxGrants, long keptMillis) {
        this.maxUsers = maxUsers;
        this.maxGrants = maxGrants;
        this.keptMillis = keptMillis;
    }

    /** @return the SHA-256 digest of the path, in lower-case hexadecimal: the name of the user in the ledger */
    static String digest(String path) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(path.getBytes(StandardCharsets.UTF_8));
            char[] text = new char[hash.length * 2];
            for (int i = 0; i < hash.length; i++) {
                text[2 * i] = HEX[(hash[i] >> NIBBLE_BITS) & NIBBLE_MASK];
                text[2 * i + 1] = HEX[hash[i] & NIBBLE_MASK];
            }
            return new String(text);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** @return true if the value can name a user in the ledger */
    static boolean isDigest(String value) {
        return value != null && DIGEST.matcher(value).matches();
    }

    /**
     * @return the path for the audit: each character that hides text replaced, and a path over
     *         {@link #MAX_LABEL_LENGTH} cut there and ended with the marker "(+N)" for the N characters left out
     */
    static String label(String path) {
        return SudoAudit.cleanText(path);
    }

    /**
     * @return true if the value is a path that {@link #label(String)} gives: a text of at most
     *         {@link #MAX_LABEL_LENGTH} characters, or a body of at most that many characters and then one
     *         marker. An unsafe character outside the basic plane has two units
     *         of text and becomes one character, so the body can be shorter than the cut and the marker does not
     *         start at a fixed index.
     */
    static boolean isLabel(String value) {
        if (value == null || value.codePoints().anyMatch(SafeText::isUnsafe)) {
            return false;
        }
        if (value.length() <= MAX_LABEL_LENGTH) {
            return true;
        }
        Matcher marker = CUT_MARKER.matcher(value);
        return marker.find() && marker.start() <= MAX_LABEL_LENGTH;
    }

    /**
     * Takes a grant of the budget of the user, if the user has fewer than {@code maxGrants} grants
     * in the window.
     *
     * @param path the path of the real user
     * @return the instant of the grant, to give it back if the elevation does not happen; empty when
     *         the budget of the user is spent
     */
    OptionalLong reserve(String path, long now, long windowMillis) {
        String user = digest(path);
        Grants held = grants.get(user);
        if (held != null) {
            forgetOutdated(held.times, now);
            if (countSince(held, now - windowMillis) >= maxGrants) {
                return OptionalLong.empty();
            }
        }
        add(user, label(path), now, now);
        return OptionalLong.of(now);
    }

    /** Counts a grant that another node made: the user keeps at most {@code maxGrants} instants. */
    void countRemote(String digest, long now) {
        add(digest, null, now, now);
    }

    /** Gives back a grant that did not happen. */
    void cancel(String path, long at) {
        String user = digest(path);
        Grants held = grants.get(user);
        if (held != null && held.times.removeLastOccurrence(at) && held.times.isEmpty()) {
            grants.remove(user);
        }
    }

    /** Forgets every grant: a revocation of every elevation gives each user its budget back. */
    void clear() {
        grants.clear();
    }

    /** @return the number of grants of each user since this instant, by digest, for the users that have one */
    Map<String, Integer> counts(long since) {
        Map<String, Integer> counts = new TreeMap<>();
        grants.forEach((user, held) -> {
            int count = countSince(held, since);
            if (count > 0) {
                counts.put(user, count);
            }
        });
        return counts;
    }

    /**
     * @return the users with the most grants since this instant, most first, at most this many: each
     *         one by its path when this node knows it, by the start of its digest otherwise
     */
    List<Map.Entry<String, Integer>> largest(long since, int max) {
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>();
        grants.forEach((user, held) -> {
            int count = countSince(held, since);
            if (count > 0) {
                String shown = held.label == null ? "sha256:" + user.substring(0, SHOWN_DIGEST_LENGTH) : held.label;
                sorted.add(Map.entry(shown, count));
            }
        });
        sorted.sort(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey()));
        return sorted.subList(0, Math.min(max, sorted.size()));
    }

    /** @return a copy of the grants that still count, by digest, for the file of the state */
    Map<String, Kept> all(long now) {
        Map<String, Kept> copy = new LinkedHashMap<>();
        long since = now - keptMillis;
        grants.forEach((user, held) -> {
            List<Long> kept = new ArrayList<>();
            held.times.forEach(at -> {
                if (at > since) {
                    kept.add(at);
                }
            });
            if (!kept.isEmpty()) {
                copy.put(user, new Kept(kept, held.label));
            }
        });
        return copy;
    }

    /**
     * Takes back the grants of the file, the oldest first, so that the order of the last grants
     * stays; an instant in the future of the clock counts as now.
     */
    void restore(Map<String, Kept> kept, long now) {
        List<Map.Entry<String, Long>> instants = new ArrayList<>();
        kept.forEach((user, held) -> held.getTimes().forEach(at -> instants.add(Map.entry(user, Math.min(at, now)))));
        instants.sort(Map.Entry.comparingByValue());
        instants.forEach(instant -> add(instant.getKey(), kept.get(instant.getKey()).getLabel(), instant.getValue(), now));
    }

    private static int countSince(Grants held, long since) {
        return (int) held.times.stream().filter(at -> at > since).count();
    }

    private void add(String user, String label, long at, long now) {
        if (at <= now - keptMillis) {
            return;
        }
        // Taken out and put back: the user moves to the end of the order of the last grants.
        Grants held = grants.remove(user);
        if (held == null) {
            makeRoom();
            held = new Grants();
        }
        grants.put(user, held);
        if (label != null) {
            held.label = label;
        }
        held.times.addLast(at);
        while (held.times.size() > maxGrants) {
            held.times.removeFirst();
        }
    }

    /** The user whose last grant came first leaves: the first one of the order, at a constant cost. */
    private void makeRoom() {
        Iterator<String> oldestFirst = grants.keySet().iterator();
        while (grants.size() >= maxUsers && oldestFirst.hasNext()) {
            oldestFirst.next();
            oldestFirst.remove();
        }
    }

    private void forgetOutdated(Deque<Long> times, long now) {
        long since = now - keptMillis;
        times.removeIf(at -> at <= since);
    }

    /** The grants of one user, and its path when this node knows it. */
    private static final class Grants {
        private final Deque<Long> times = new ArrayDeque<>();
        private String label;
    }

    /** The grants of one user that the file keeps, with its path for the audit. Immutable. */
    static final class Kept {
        private final List<Long> times;
        private final String label;

        /**
         * @param times the instants of the grants
         * @param label the path of the user for the audit, as {@link #label(String)} gives it; null when unknown
         */
        Kept(List<Long> times, String label) {
            this.times = List.copyOf(times);
            this.label = label;
        }

        List<Long> getTimes() {
            return times;
        }

        /** @return the path of the user for the audit; null when this node never granted the user */
        String getLabel() {
            return label;
        }
    }
}
