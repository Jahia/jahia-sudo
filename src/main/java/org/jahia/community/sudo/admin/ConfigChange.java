package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.config.SudoSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * An effective change of the configuration: the keys that the module reads and whose value
 * changed, where the change came from, and when. Immutable.
 */
public final class ConfigChange {

    /** Where a change came from. */
    public enum Origin {
        /** The page of the administration on this node: the user is known. */
        PAGE,
        /** The page of the administration on another node of the cluster: the user and the node are known. */
        CLUSTER,
        /** Anything else, such as an edit of the file: the author is unknown. */
        FILE,
        /** A change made while the module was not running on this node: the author is unknown. */
        OFFLINE,
        /**
         * The first file of a fresh installation: the module started with no configuration, and the
         * file that it ships reached it afterwards. This is its start, not a change, and nothing reports it.
         */
        INSTALLATION;

        /** @return the name that the audit and the mail use */
        public String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Who made a change, and from where: what is not known is null. */
    private static final class Source {

        private final Origin origin;
        private final String user;
        private final String node;
        private final String address;

        private Source(Origin origin, String user, String node, String address) {
            this.origin = origin;
            this.user = user;
            this.node = node;
            this.address = address;
        }
    }

    private final List<KeyChange> changes;
    private final Source source;
    private final long time;
    private final boolean notifyBefore;
    private final boolean notifyAfter;

    private ConfigChange(List<KeyChange> changes, Source source, long time, boolean notifyBefore,
            boolean notifyAfter) {
        this.changes = Collections.unmodifiableList(new ArrayList<>(changes));
        this.source = source;
        this.time = time;
        this.notifyBefore = notifyBefore;
        this.notifyAfter = notifyAfter;
    }

    /**
     * @return the keys that the module reads and whose value changed, ordered by key; a key that is
     *         empty differs from a key that is not set. Empty when nothing that the module reads changed.
     */
    public static List<KeyChange> diff(Map<String, String> before, Map<String, String> after) {
        Map<String, String> oldKnown = ConfigProperties.known(before);
        Map<String, String> newKnown = ConfigProperties.known(after);
        TreeSet<String> keys = new TreeSet<>(oldKnown.keySet());
        keys.addAll(newKnown.keySet());
        List<KeyChange> changes = new ArrayList<>();
        for (String key : keys) {
            if (!Objects.equals(oldKnown.get(key), newKnown.get(key))) {
                changes.add(new KeyChange(key, oldKnown.get(key), newKnown.get(key)));
            }
        }
        return changes;
    }

    /**
     * @param before the properties before the change
     * @param after  the properties after the change
     * @param origin where the change came from
     * @param user   the real user for a change of the page; null for another change
     * @param time   when the module read the change, in milliseconds since the epoch
     * @return the change; its list of keys is empty when nothing that the module reads changed
     */
    static ConfigChange of(Map<String, String> before, Map<String, String> after, Origin origin, String user,
            long time) {
        return of(before, after, origin, user, null, time);
    }

    /**
     * @param node the node of the cluster where the page saved the change, for a change of the
     *             cluster; null otherwise
     * @see #of(Map, Map, Origin, String, long)
     */
    static ConfigChange of(Map<String, String> before, Map<String, String> after, Origin origin, String user,
            String node, long time) {
        boolean hasAuthor = origin == Origin.PAGE || origin == Origin.CLUSTER;
        Source source = new Source(origin, hasAuthor ? user : null, origin == Origin.CLUSTER ? node : null, null);
        return new ConfigChange(diff(before, after), source, time,
                SudoSettings.fromProperties(before).isNotifyOnConfigChange(),
                SudoSettings.fromProperties(after).isNotifyOnConfigChange());
    }

    /**
     * @return the same change, saved from the page of another node of the cluster by the user; the
     *         node announced it after the change arrived
     */
    ConfigChange fromCluster(String author, String origin) {
        return new ConfigChange(changes, new Source(Origin.CLUSTER, author, origin, source.address), time, notifyBefore,
                notifyAfter);
    }

    /** @return the same change, saved by a client with this address */
    ConfigChange from(String clientAddress) {
        return new ConfigChange(changes, new Source(source.origin, source.user, source.node, clientAddress), time,
                notifyBefore, notifyAfter);
    }

    public boolean isEmpty() {
        return changes.isEmpty();
    }

    public List<KeyChange> getChanges() {
        return changes;
    }

    /** @return the names of the keys that changed, ordered */
    public List<String> getKeys() {
        List<String> keys = new ArrayList<>();
        changes.forEach(change -> keys.add(change.getKey()));
        return keys;
    }

    /** @return the names of the keys that the change removed, ordered: each one now takes its default */
    public List<String> getRemovedKeys() {
        List<String> keys = new ArrayList<>();
        changes.stream().filter(change -> change.getNewValue() == null).forEach(change -> keys.add(change.getKey()));
        return keys;
    }

    public Origin getOrigin() {
        return source.origin;
    }

    /** @return the real user who saved the page; null for a change of the file */
    public String getUser() {
        return source.user;
    }

    /** @return the node of the cluster where the page saved the change; null when it is not a change of the cluster */
    public String getNode() {
        return source.node;
    }

    /** @return the address of the client that saved the page of this node; null for another change */
    public String getAddress() {
        return source.address;
    }

    public long getTime() {
        return time;
    }

    /**
     * @return true if a mail must tell about this change: the notifications were on before or are on
     *         after it, so turning them off sends one last mail
     */
    public boolean isToNotify() {
        return notifyBefore || notifyAfter;
    }

    /** @return whether the notifications are on after this change */
    public boolean isNotifyAfter() {
        return notifyAfter;
    }

    /** @return true if this change turned the notifications off: its mail is the last one */
    public boolean isLastNotification() {
        return notifyBefore && !notifyAfter;
    }
}
