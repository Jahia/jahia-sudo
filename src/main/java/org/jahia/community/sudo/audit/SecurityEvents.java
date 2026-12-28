package org.jahia.community.sudo.audit;

import org.jahia.community.sudo.throttle.RateBudget;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.osgi.service.event.Event;
import org.osgi.service.event.EventAdmin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * Posts the main facts of the audit trail on the OSGi event bus, for a module that keeps a security
 * log, such as Security Event Log. The topic is {@value #TOPIC_PREFIX} followed by the event type.
 * <p>
 * The delivery is asynchronous, and nobody has to listen: with no consumer the event is dropped. A
 * failure to post never breaks the operation that it reports. An event never holds a proof or the
 * value of a setting. The audit log of {@link SudoAudit} stays the complete trail.
 */
@Component(service = SecurityEvents.class, immediate = true)
public class SecurityEvents {

    public static final String TOPIC_PREFIX = "org/jahia/community/security/audit/";

    /** The refusals of one kind that one user, or one address, can post in a minute. */
    static final int REFUSALS_PER_MINUTE = 10;
    /** The refused logins of root that one node posts in a minute: a client needs no account to cause one. */
    static final int ROOT_REFUSALS_PER_MINUTE = 100;
    /** The most users and addresses that the limit remembers. The oldest one leaves first. */
    static final int MAX_BUDGETS = 10_000;

    /** The most ended elevations that a node remembers, to post the end of each one only once. */
    static final int MAX_ENDED = 10_000;
    /** The longest text of an IPv6 address. A longer one is not an address, and must not fill the memory. */
    private static final int MAX_ADDRESS_LENGTH = 45;

    private static final Logger LOGGER = LoggerFactory.getLogger(SecurityEvents.class);
    private static final long MINUTE_MILLIS = 60_000L;
    private static final char REPLACEMENT = ' ';

    private static final String CATEGORY = "sudo";
    private static final String SUCCESS = "success";
    private static final String FAILURE = "failure";
    private static final String DENIED = "denied";

    private static final String ACTOR = "actor";
    private static final String TARGET = "target";
    private static final String REASON = "reason";
    private static final String SOURCE_IP = "sourceIp";
    private static final String SILENCED = "silencedEvents";

    private final AtomicReference<EventAdmin> eventAdmin = new AtomicReference<>();
    private final LongSupplier clock;
    private final RateBudget rootRefusals;
    private final Map<String, RateBudget> userBudgets = new BoundedMap<>(MAX_BUDGETS);
    /** Apart from the users: a client with many addresses must not push out the limits of the users. */
    private final Map<String, RateBudget> addressBudgets = new BoundedMap<>(MAX_BUDGETS);
    private final Set<String> endedElevations = Collections.newSetFromMap(new BoundedMap<>(MAX_ENDED));

    public SecurityEvents() {
        this(null, System::currentTimeMillis);
    }

    /** For the tests. */
    public SecurityEvents(EventAdmin eventAdmin, LongSupplier clock) {
        this.eventAdmin.set(eventAdmin);
        this.clock = clock;
        this.rootRefusals = new RateBudget(clock, ROOT_REFUSALS_PER_MINUTE, MINUTE_MILLIS);
    }

    /** Optional: an elevation must work even if the event bus is not there. */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    public void setEventAdmin(EventAdmin service) {
        eventAdmin.set(service);
    }

    /** Clears the bus only if it is still this one: OSGi can give the new bus before it takes the old one away. */
    public void unsetEventAdmin(EventAdmin service) {
        eventAdmin.compareAndSet(service, null);
    }

    /** A user starts to act as the target account. */
    public void elevationStarted(Account user, Account target, String rule, String proof, long seconds, String address) {
        Map<String, Object> properties = accounts(user, target);
        put(properties, "rule", rule);
        put(properties, "proofType", proof);
        properties.put("durationSeconds", seconds);
        put(properties, SOURCE_IP, address);
        send("SUDO_ELEVATION_STARTED", SUCCESS, properties);
    }

    /**
     * The module refuses an elevation. A request with no signed-in user chooses every value, so its
     * event names neither the target nor the type of the proof.
     *
     * @param user         the user who asks, or null when nobody is signed in
     * @param target       the name of the target account, as the user typed it
     * @param isWrongProof true when the proof was checked and was wrong
     */
    public void elevationRefused(Account user, String target, String proof, String reason, boolean isWrongProof,
            String address) {
        Map<String, Object> properties = accounts(user, null);
        if (user != null) {
            put(properties, TARGET, target);
            put(properties, "proofType", proof);
        }
        put(properties, REASON, reason);
        put(properties, SOURCE_IP, address);
        sendLimited("SUDO_ELEVATION_REFUSED", isWrongProof ? FAILURE : DENIED, properties,
                reason + '/' + (user == null ? "" : user.path));
    }

    /**
     * An elevation ends. Requests that a page sends in parallel can all find the same end: this node
     * posts it once.
     *
     * @param elevationId the identifier of the elevation, or null when the record cannot be read. The
     *                    event does not hold it.
     * @param target  the target account, or null when the record cannot be read
     * @param address the address of the client, or null when it is not known
     */
    public void elevationEnded(String elevationId, Account user, Account target, String reason, String address) {
        if (elevationId != null && !isFirstEnd(elevationId)) {
            return;
        }
        Map<String, Object> properties = accounts(user, target);
        put(properties, REASON, reason);
        put(properties, SOURCE_IP, address);
        send("SUDO_ELEVATION_ENDED", SUCCESS, properties);
    }

    /** An operator ends every elevation. The event is a failure when a node may still honour one. */
    public void allElevationsEnded(String reach, boolean isKept, int silentNodes, boolean isComplete) {
        Map<String, Object> properties = new HashMap<>();
        put(properties, "reach", reach);
        properties.put("kept", isKept);
        properties.put("silentNodes", silentNodes);
        send("SUDO_ELEVATIONS_REVOKED", isComplete ? SUCCESS : FAILURE, properties);
    }

    /** The module ends an HTTP session that holds the target account of its own elevation. */
    public void sessionInvalidated(Account user, Account target, String reason) {
        Map<String, Object> properties = accounts(user, target);
        put(properties, REASON, reason);
        send("SUDO_SESSION_INVALIDATED", SUCCESS, properties);
    }

    /**
     * The module refuses the direct login of root.
     *
     * @param via      the check that refused root
     * @param resolved the address that the allow-list was asked about, or null when it is not known
     * @param remote   the address that the container gives
     */
    public void rootLoginRefused(String via, String resolved, String remote, String method, String path) {
        Map<String, Object> properties = new HashMap<>();
        String address = resolved == null ? remote : resolved;
        put(properties, "via", via);
        put(properties, SOURCE_IP, address);
        put(properties, "remoteAddress", remote);
        put(properties, "method", method);
        put(properties, "path", path);
        long silenced = budget(addressBudgets, addressKey(address)).admit();
        if (silenced == RateBudget.REFUSED) {
            return;
        }
        long silencedOnTheNode = rootRefusals.admit();
        if (silencedOnTheNode == RateBudget.REFUSED) {
            rootRefusals.addSilenced(silenced);
            return;
        }
        sendCounted("ROOT_LOGIN_REFUSED", DENIED, properties, silenced + silencedOnTheNode);
    }

    /** A user saves the settings on the settings page. The event names the keys, never their values. */
    public void settingsChanged(String user, Collection<String> keys, Collection<String> removedKeys) {
        Map<String, Object> properties = new HashMap<>();
        put(properties, ACTOR, user);
        put(properties, "changedSettings", String.join(", ", keys));
        put(properties, "removedSettings", String.join(", ", removedKeys));
        send("SUDO_SETTINGS_CHANGED", SUCCESS, properties);
    }

    /** A user with no permission asks to read or to save the settings. */
    public void settingsRefused(String user, String operation, String address) {
        Map<String, Object> properties = new HashMap<>();
        put(properties, ACTOR, user);
        put(properties, "operation", operation);
        put(properties, SOURCE_IP, address);
        sendLimited("SUDO_SETTINGS_REFUSED", DENIED, properties, "settings/" + operation + '/' + user);
    }

    private static Map<String, Object> accounts(Account user, Account target) {
        Map<String, Object> properties = new HashMap<>();
        if (user != null) {
            put(properties, ACTOR, user.name);
            put(properties, "actorPath", user.path);
        }
        if (target != null) {
            put(properties, TARGET, target.name);
            put(properties, "targetPath", target.path);
        }
        return properties;
    }

    /** Posts an event that a client can repeat at will, within the limit of its key. */
    private void sendLimited(String type, String outcome, Map<String, Object> properties, String key) {
        long silenced = budget(userBudgets, key).admit();
        if (silenced != RateBudget.REFUSED) {
            sendCounted(type, outcome, properties, silenced);
        }
    }

    private boolean isFirstEnd(String elevationId) {
        synchronized (endedElevations) {
            return endedElevations.add(elevationId);
        }
    }

    private static String addressKey(String address) {
        return address != null && address.length() > MAX_ADDRESS_LENGTH ? "tooLong" : address;
    }

    private RateBudget budget(Map<String, RateBudget> budgets, String key) {
        synchronized (budgets) {
            return budgets.computeIfAbsent(key, k -> new RateBudget(clock, REFUSALS_PER_MINUTE, MINUTE_MILLIS));
        }
    }

    /** Adds the number of events that the limit left out since the last one, when there are some. */
    private void sendCounted(String type, String outcome, Map<String, Object> properties, long silenced) {
        if (silenced > 0) {
            properties.put(SILENCED, silenced);
        }
        send(type, outcome, properties);
    }

    private void send(String type, String outcome, Map<String, Object> properties) {
        EventAdmin admin = eventAdmin.get();
        if (admin == null) {
            return;
        }
        properties.put("category", CATEGORY);
        properties.put("outcome", outcome);
        try {
            admin.postEvent(new Event(TOPIC_PREFIX + type, properties));
        } catch (RuntimeException e) {
            LOGGER.warn("Cannot post the security event {}: {}", type, e.toString());
        }
    }

    /** Leaves out a missing value, and replaces each character that can break or reorder a line. */
    private static void put(Map<String, Object> properties, String name, String value) {
        if (value != null && !value.isEmpty()) {
            properties.put(name, SafeText.replaceUnsafe(value, REPLACEMENT));
        }
    }

    /** Keeps the last used entries, up to a number. Not thread-safe. */
    private static final class BoundedMap<V> extends LinkedHashMap<String, V> {
        private static final long serialVersionUID = 1L;
        private final int maxEntries;

        private BoundedMap(int maxEntries) {
            super(16, 0.75f, true);
            this.maxEntries = maxEntries;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
            return size() > maxEntries;
        }
    }

    /** The name and the path of an account. Immutable. */
    public static final class Account {
        private final String name;
        private final String path;

        public Account(String name, String path) {
            this.name = name;
            this.path = path;
        }

        /** The account of a path, when only the path is known: its name is the last part of the path. */
        public static Account ofPath(String path) {
            return new Account(path.substring(path.lastIndexOf('/') + 1), path);
        }
    }
}
