package org.jahia.community.sudo.admin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The changes that reached this node of a cluster with no announcement of a save of the page. The
 * announcement of the node that saved can come just after its change: such a change waits a short
 * time for it, before it counts as a change of the file. A change is never dropped: it leaves with
 * its announcement, at the end of its wait, or when the module stops. Thread-safe.
 */
final class UnannouncedChanges {

    /** How long a change waits for its announcement; shorter than the burst of the mail. */
    static final long PAIRING_MILLIS = 2000L;
    /** Changes that may wait at the same time; an older one beyond it leaves at once. */
    static final int MAX_WAITING = 16;

    private final Map<String, ConfigChange> waiting = new LinkedHashMap<>();

    /**
     * @param revision the revision of the settings after the change
     * @return the changes that must leave now: an older change with the same revision, or the
     *         oldest one when too many wait
     */
    synchronized List<ConfigChange> hold(String revision, ConfigChange change) {
        List<ConfigChange> leaving = new ArrayList<>();
        ConfigChange older = waiting.remove(revision);
        if (older != null) {
            leaving.add(older);
        }
        waiting.put(revision, change);
        while (waiting.size() > MAX_WAITING) {
            String oldest = waiting.keySet().iterator().next();
            leaving.add(waiting.remove(oldest));
        }
        return leaving;
    }

    /** @return the change that waits for the announcement of this revision */
    synchronized Optional<ConfigChange> claim(String revision) {
        return Optional.ofNullable(waiting.remove(revision));
    }

    /** @return true if this very change still waited, and leaves now */
    synchronized boolean release(String revision, ConfigChange change) {
        return waiting.remove(revision, change);
    }

    /** @return every change that waits; none waits afterwards */
    synchronized List<ConfigChange> releaseAll() {
        List<ConfigChange> all = new ArrayList<>(waiting.values());
        waiting.clear();
        return all;
    }
}
