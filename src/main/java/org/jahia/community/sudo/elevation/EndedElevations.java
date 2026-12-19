package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.cluster.EndedElevation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The elevations that the module ended one by one before their expiry, which the node refuses
 * until they expire, plus a margin. The oldest entry comes first. Not thread-safe: {@link Revocation}
 * guards it.
 */
final class EndedElevations {

    private final int capacity;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    /** The ended elevations that came back and that this node audited already. */
    private final Set<String> audited = new HashSet<>();

    EndedElevations(int capacity) {
        this.capacity = capacity;
    }

    boolean contains(String id) {
        return entries.containsKey(id);
    }

    /** @return true if the list holds this elevation and it still matters at this time and under this epoch */
    boolean isActive(String id, long now, long epoch) {
        Entry entry = entries.get(id);
        return entry != null && now < entry.forgetAt && entry.elevation.getEpoch() >= epoch;
    }

    boolean isFull() {
        return entries.size() >= capacity;
    }

    int size() {
        return entries.size();
    }

    /** Adds an elevation that is not in the list yet, as the newest one, until the given time. */
    void add(EndedElevation elevation, long forgetAt) {
        entries.put(elevation.getId(), new Entry(elevation, forgetAt));
    }

    /** @return true the first time only, for an elevation of the list */
    boolean claimAudit(String id) {
        return entries.containsKey(id) && audited.add(id);
    }

    /**
     * Forgets what no longer matters: an elevation past its expiry and margin, and an elevation
     * granted under an older epoch than the one of the node, which the epoch refuses already.
     */
    void forgetOutdated(long now, long epoch) {
        Iterator<Map.Entry<String, Entry>> iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Entry> next = iterator.next();
            Entry entry = next.getValue();
            if (now >= entry.forgetAt || entry.elevation.getEpoch() < epoch) {
                iterator.remove();
                audited.remove(next.getKey());
            }
        }
    }

    /** @return the highest epoch of the list; -1 when it is empty */
    long highestEpoch() {
        long highest = -1L;
        for (Entry entry : entries.values()) {
            highest = Math.max(highest, entry.elevation.getEpoch());
        }
        return highest;
    }

    void clear() {
        entries.clear();
        audited.clear();
    }

    /** @return the newest elevations of the list, at most this many, oldest first */
    List<EndedElevation> newest(int max) {
        List<EndedElevation> all = all();
        return all.subList(Math.max(0, all.size() - max), all.size());
    }

    /** @return every elevation of the list, oldest first */
    List<EndedElevation> all() {
        List<EndedElevation> all = new ArrayList<>(entries.size());
        entries.values().forEach(entry -> all.add(entry.elevation));
        return all;
    }

    /** An ended elevation and the time at which the node forgets it. Immutable. */
    private static final class Entry {
        private final EndedElevation elevation;
        private final long forgetAt;

        private Entry(EndedElevation elevation, long forgetAt) {
            this.elevation = elevation;
            this.forgetAt = forgetAt;
        }
    }
}
