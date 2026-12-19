package org.jahia.community.sudo.cluster;

import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.services.hazelcast.HazelcastTopic;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The messages between the nodes of a cluster, on a topic of the Hazelcast of Jahia.
 * <p>
 * The clustering bundle of Jahia gives the topic service only when the cluster is on. Without it,
 * as on a single server, this component sends nothing and logs nothing: the module behaves as on
 * a single server. A message of this node comes back to it from the topic, and is ignored.
 * <p>
 * A node of a cluster honours an elevation only while it can hear the revocations of the other
 * nodes: from its start until another node answered its question, and while it cannot listen or
 * send, it honours and grants none. A node alone in its cluster starts after a bounded wait.
 * <p>
 * Each message that comes from the cluster is input: it is checked before any listener reads it,
 * and a message that is not valid is ignored, with an audit warning at most once a minute.
 */
@Component(service = SudoCluster.class, immediate = true)
public class SudoCluster {

    /** The name of the topic, shared by every node that runs the module. */
    static final String TOPIC = "org.jahia.community.sudo";
    /** How often the node checks its state. */
    public static final long TICK_MILLIS = 5_000L;
    /** How often each node tells its epoch, so that a node that missed a message learns it. */
    public static final long HEARTBEAT_MILLIS = 30_000L;
    /**
     * How long a node that starts waits for another node before it starts alone: longer than the
     * timer of the other nodes, so that a node that misses the answers still hears a timer first.
     */
    public static final long SYNC_WAIT_MILLIS = 35_000L;
    /** How long a node of a cluster waits for the topic service at its start. */
    public static final long TOPIC_WAIT_MILLIS = 60_000L;
    /** A node that this node has not heard for this long is not named any more. */
    public static final long NODE_SILENCE_MILLIS = 90_000L;
    /** The nodes that this node keeps track of. */
    public static final int MAX_NODES = 64;
    /**
     * How long the messages of the node fail before the node says that it cannot send. Meanwhile it
     * honours no elevation, but it keeps deny: one failure alone does not open the login of root.
     */
    public static final long SEND_FAILURE_GRACE_MILLIS = 3 * TICK_MILLIS;
    private static final long NO_FAILURE = -1L;

    private static final Logger LOGGER = LoggerFactory.getLogger(SudoCluster.class);
    private static final String NO_TOPIC_SERVICE = "NO_TOPIC_SERVICE";

    private final List<ClusterListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicReference<Connection> connection = new AtomicReference<>();
    private final AtomicReference<HazelcastTopic> boundTopic = new AtomicReference<>();
    private final AtomicReference<ClusterRole> role = new AtomicReference<>(ClusterRole.ofThisServer());
    private final AtomicReference<LongSupplier> clock = new AtomicReference<>(System::currentTimeMillis);
    private final IgnoredMessages ignored = new IgnoredMessages(this::now);
    /** When this node last heard each other node; bounded, the oldest entry leaves first. */
    private final Map<String, Long> heardAt = new LinkedHashMap<>();
    private final Object lock = new Object();

    private ClusterState state = ClusterState.STARTING;
    private boolean wasUnavailable;
    private boolean stopped;
    private long startedAt = System.currentTimeMillis();
    private long syncDeadline = Long.MAX_VALUE;
    private long nextHeartbeatAt = Long.MAX_VALUE;
    /** When the messages of the node started to fail; {@link #NO_FAILURE} while they leave. */
    private long sendFailingSince = NO_FAILURE;
    private ScheduledExecutorService timer;

    /** Replaces the role of this server; for tests. */
    public void setRole(ClusterRole clusterRole) {
        role.set(clusterRole);
    }

    /** Replaces the clock; the wait for the topic service starts again. For tests. */
    public void setClock(LongSupplier testClock) {
        clock.set(testClock);
        synchronized (lock) {
            startedAt = testClock.getAsLong();
        }
    }

    /** Starts the timer of the node. */
    @Activate
    public void activate() {
        ScheduledExecutorService started = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "jahia-sudo-cluster");
            thread.setDaemon(true);
            return thread;
        });
        started.scheduleWithFixedDelay(this::tickSafely, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS);
        synchronized (lock) {
            timer = started;
        }
    }

    /** Stops the timer. The module stops: the topic that goes away then is no event. */
    @Deactivate
    public void deactivate() {
        ScheduledExecutorService running;
        synchronized (lock) {
            stopped = true;
            running = timer;
            timer = null;
        }
        if (running != null) {
            running.shutdownNow();
        }
    }

    /** The topic service of the clustering bundle, when the cluster is on. */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    public void bindTopic(HazelcastTopic topic) {
        boundTopic.set(topic);
        if (!role.get().isClusterOn()) {
            // A single server: there is no other node to listen to, and nothing to say about it.
            LOGGER.debug("The cluster is off: the sudo module sends no message");
            return;
        }
        connect(topic);
    }

    public void unbindTopic(HazelcastTopic topic) {
        boundTopic.compareAndSet(topic, null);
        Connection current = connection.get();
        if (current != null && current.topic == topic && connection.compareAndSet(current, null)) {
            current.close();
            boolean isStopped;
            synchronized (lock) {
                isStopped = stopped;
            }
            if (!isStopped) {
                unavailable(NO_TOPIC_SERVICE);
            }
        }
    }

    /** Listens to the topic, then asks the other nodes for their epoch. */
    private void connect(HazelcastTopic topic) {
        if (!MessageFields.isNode(nodeId())) {
            LOGGER.warn("The cluster is on, but its node identifier (cluster.node.serverId) cannot name this node in"
                    + " a message: the sudo module tells the other nodes nothing");
            unavailable("INVALID_NODE_ID");
            return;
        }
        String listenerId;
        try {
            listenerId = topic.addListener(TOPIC, this::receive);
        } catch (RuntimeException e) {
            LOGGER.warn("The sudo module cannot listen to the other nodes of the cluster", e);
            unavailable(e.getClass().getSimpleName());
            return;
        }
        Connection previous = connection.getAndSet(new Connection(topic, listenerId));
        if (previous != null) {
            previous.close();
        }
        starting();
        if (askTheOthers()) {
            listeners.forEach(SudoCluster::connected);
        }
    }

    /**
     * Asks the other nodes for their epoch, once a listener can merge the answers.
     *
     * @return false when the question could not leave
     */
    private boolean askTheOthers() {
        if (listeners.stream().noneMatch(ClusterListener::readsEpochs)) {
            return true;
        }
        return publish(ClusterMessage.sync(nodeId()));
    }

    /** @return true when this node can send messages to the other nodes of a cluster */
    public boolean isActive() {
        return connection.get() != null && MessageFields.isNode(nodeId());
    }

    /** @return the identifier of this node in the cluster; null when the cluster is off */
    public String nodeId() {
        return role.get().nodeId();
    }

    /** @return true on the processing node of a cluster and on a single server */
    public boolean isProcessingServer() {
        return role.get().isProcessingServer();
    }

    /** @return true when Jahia runs in a cluster, even when this node cannot talk to the others */
    public boolean isClusterOn() {
        return role.get().isClusterOn();
    }

    /** @return whether this node can hear the revocations of the other nodes */
    public ClusterState state() {
        if (!isClusterOn()) {
            return ClusterState.SINGLE_SERVER;
        }
        synchronized (lock) {
            return state;
        }
    }

    /** @return true when this node may grant and honour elevations: a single server, or a node that hears the others */
    public boolean allowsElevations() {
        ClusterState current = state();
        return current == ClusterState.SINGLE_SERVER || current == ClusterState.READY;
    }

    /** @return the nodes that this node heard in the last {@link #NODE_SILENCE_MILLIS}, sorted */
    public Set<String> recentNodes() {
        long since = now() - NODE_SILENCE_MILLIS;
        Set<String> nodes = new TreeSet<>();
        synchronized (lock) {
            heardAt.forEach((node, at) -> {
                if (at >= since) {
                    nodes.add(node);
                }
            });
        }
        return Collections.unmodifiableSet(nodes);
    }

    /**
     * Listens to the messages of the other nodes.
     *
     * @return what stops the listening
     */
    public Runnable subscribe(ClusterListener listener) {
        boolean isFirstReader = listener.readsEpochs() && listeners.stream().noneMatch(ClusterListener::readsEpochs);
        listeners.add(listener);
        if (isActive() && (!isFirstReader || state() == ClusterState.READY || askTheOthers())) {
            connected(listener);
        }
        return () -> listeners.remove(listener);
    }

    /**
     * Sends a message to the other nodes. It does nothing on a single server. A failure is audited
     * once, and the node fails closed until a message leaves again: it honours no elevation. If the
     * messages still fail after {@link #SEND_FAILURE_GRACE_MILLIS}, the node is unavailable.
     *
     * @return true if the message left for the other nodes
     */
    public boolean publish(ClusterMessage message) {
        return send(message, false);
    }

    /**
     * @param quiet true while the node tries again: a failure then writes no new audit line
     * @return true if the message left
     */
    private boolean send(ClusterMessage message, boolean quiet) {
        Connection current = connection.get();
        if (current == null || !isActive()) {
            return false;
        }
        try {
            current.topic.send(TOPIC, message.encode());
            return true;
        } catch (RuntimeException e) {
            LOGGER.debug("The message could not be sent to the cluster", e);
            if (!quiet && startsToFail()) {
                SudoAudit.warn("sudo: CLUSTER_SEND_FAILED kind={} reason={}", message.getKind().label(),
                        e.getClass().getSimpleName());
            }
            return false;
        }
    }

    /**
     * The first failure of a message: the node stops honouring elevations at once, since the other
     * nodes may not hear what it ends. It is not yet unavailable: Hazelcast throws on a send only when
     * its instance stops, and a node that hears the others answers their questions again.
     *
     * @return true if the messages left until now
     */
    private boolean startsToFail() {
        synchronized (lock) {
            if (state == ClusterState.UNAVAILABLE || sendFailingSince != NO_FAILURE) {
                return false;
            }
            sendFailingSince = now();
            if (state == ClusterState.READY) {
                wasUnavailable = true;
            }
            state = ClusterState.STARTING;
            return true;
        }
    }

    /** A message that a listener refuses after reading it, such as an epoch far in the future. */
    public void reportIgnored(String reason) {
        ignored.ignored(reason);
    }

    /**
     * The clock of the node: it ends the waits, tries again what failed, and runs the timer of the
     * listeners. The timer of the component calls it every {@link #TICK_MILLIS}.
     */
    public void tick() {
        if (!isClusterOn()) {
            return;
        }
        long now = now();
        ClusterState current;
        boolean beat = false;
        synchronized (lock) {
            current = state;
            if (connection.get() != null && current != ClusterState.UNAVAILABLE && now >= nextHeartbeatAt) {
                nextHeartbeatAt = now + HEARTBEAT_MILLIS;
                beat = true;
            }
        }
        if (current == ClusterState.STARTING && isFailingToSend()) {
            sendAgain(now);
        } else if (current == ClusterState.STARTING) {
            endTheWaits(now);
        } else if (current == ClusterState.UNAVAILABLE) {
            tryAgain();
        }
        if (beat) {
            listeners.forEach(listener -> notify(listener, ClusterListener::onHeartbeat));
        }
        listeners.forEach(listener -> notify(listener, ClusterListener::onTick));
    }

    private void tickSafely() {
        try {
            tick();
        } catch (RuntimeException e) {
            LOGGER.warn("The timer of the sudo module failed", e);
        }
    }

    private void endTheWaits(long now) {
        boolean isConnected = connection.get() != null;
        boolean alone;
        boolean noTopic;
        synchronized (lock) {
            alone = isConnected && now >= syncDeadline;
            noTopic = !isConnected && now - startedAt >= TOPIC_WAIT_MILLIS;
        }
        if (alone) {
            // No other node answered: the node is alone in its cluster.
            ready();
        } else if (noTopic) {
            unavailable(NO_TOPIC_SERVICE);
        }
    }

    private boolean isFailingToSend() {
        synchronized (lock) {
            return sendFailingSince != NO_FAILURE;
        }
    }

    /**
     * Asks the other nodes again while the messages fail. Once a message leaves, the node waits for
     * their answer as at its start. When the failures last {@link #SEND_FAILURE_GRACE_MILLIS}, the
     * node is unavailable.
     */
    private void sendAgain(long now) {
        long since;
        synchronized (lock) {
            since = sendFailingSince;
            sendFailingSince = NO_FAILURE;
        }
        // Waiting before the question leaves: its answer can come back at once.
        starting();
        if (send(ClusterMessage.sync(nodeId()), true)) {
            listeners.forEach(SudoCluster::connected);
            return;
        }
        boolean lasted;
        synchronized (lock) {
            if (state == ClusterState.READY) {
                state = ClusterState.STARTING;
            }
            sendFailingSince = since;
            lasted = now - since >= SEND_FAILURE_GRACE_MILLIS;
        }
        if (lasted) {
            unavailable("SEND_FAILED");
        }
    }

    /** Listens again, or asks again, without a new audit line until it works. */
    private void tryAgain() {
        HazelcastTopic topic = boundTopic.get();
        if (topic == null) {
            return;
        }
        if (connection.get() == null) {
            connect(topic);
            return;
        }
        // Waiting before the question leaves: its answer can come back at once.
        starting();
        if (send(ClusterMessage.sync(nodeId()), true)) {
            listeners.forEach(SudoCluster::connected);
        } else {
            synchronized (lock) {
                state = ClusterState.UNAVAILABLE;
            }
        }
    }

    /** What the topic delivers: a message of this module, of this node or of another one. */
    void receive(Object raw) {
        ClusterMessage message;
        try {
            message = ClusterMessage.decode(raw);
        } catch (MalformedMessageException e) {
            ignored.ignored(e.getReason());
            return;
        }
        if (message.getNode().equals(nodeId())) {
            return;
        }
        boolean isAwaited = heard(message);
        boolean isMerged = false;
        for (ClusterListener listener : listeners) {
            try {
                listener.onMessage(message);
                isMerged |= listener.readsEpochs();
            } catch (RuntimeException e) {
                LOGGER.warn("A message of the cluster could not be applied", e);
            }
        }
        // Only once the epoch is merged: a request in between must not be honoured under the old one.
        if (isAwaited && isMerged) {
            ready();
        }
    }

    /** @return true if the message is the epoch of another node that this node waited for */
    private boolean heard(ClusterMessage message) {
        synchronized (lock) {
            heardAt.remove(message.getNode());
            heardAt.put(message.getNode(), now());
            while (heardAt.size() > MAX_NODES) {
                heardAt.remove(heardAt.keySet().iterator().next());
            }
            return state == ClusterState.STARTING && message.getKind() == MessageKind.EPOCH;
        }
    }

    private void starting() {
        long now = now();
        synchronized (lock) {
            if (state != ClusterState.READY) {
                state = ClusterState.STARTING;
            }
            syncDeadline = now + SYNC_WAIT_MILLIS;
            nextHeartbeatAt = now + HEARTBEAT_MILLIS;
        }
    }

    private void ready() {
        boolean cameBack;
        synchronized (lock) {
            if (state != ClusterState.STARTING || sendFailingSince != NO_FAILURE) {
                return;
            }
            state = ClusterState.READY;
            cameBack = wasUnavailable;
            wasUnavailable = false;
        }
        if (cameBack) {
            LOGGER.info("The sudo module hears the other nodes of the cluster again: elevations are honoured again");
            SudoAudit.info("sudo: CLUSTER_AVAILABLE elevations are honoured again on this node");
        }
    }

    private void unavailable(String reason) {
        synchronized (lock) {
            if (state == ClusterState.UNAVAILABLE) {
                return;
            }
            state = ClusterState.UNAVAILABLE;
            wasUnavailable = true;
            sendFailingSince = NO_FAILURE;
        }
        Optional<String> rootLogin = listeners.stream().map(SudoCluster::rootLoginWhileUnavailable)
                .filter(Objects::nonNull).findFirst();
        LOGGER.warn("The sudo module cannot talk to the other nodes of the cluster ({}): every elevation is suspended"
                + " on this node until it hears them again", reason);
        if (rootLogin.isPresent()) {
            SudoAudit.warn("sudo: CLUSTER_UNAVAILABLE reason={} root-login={} every elevation is suspended on this node"
                    + " until it hears the other nodes again", reason, rootLogin.get());
        } else {
            SudoAudit.warn("sudo: CLUSTER_UNAVAILABLE reason={} every elevation is suspended on this node until it"
                    + " hears the other nodes again", reason);
        }
    }

    private static String rootLoginWhileUnavailable(ClusterListener listener) {
        try {
            return listener.rootLoginWhileUnavailable();
        } catch (RuntimeException e) {
            LOGGER.debug("A component of the sudo module cannot tell the login of root", e);
            return null;
        }
    }

    private long now() {
        return clock.get().getAsLong();
    }

    private static void connected(ClusterListener listener) {
        notify(listener, ClusterListener::onConnected);
    }

    private static void notify(ClusterListener listener, Consumer<ClusterListener> event) {
        try {
            event.accept(listener);
        } catch (RuntimeException e) {
            LOGGER.warn("A component of the sudo module failed on an event of the cluster", e);
        }
    }

    /** A listener on the topic. Immutable. */
    private static final class Connection {
        private final HazelcastTopic topic;
        private final String listenerId;

        private Connection(HazelcastTopic topic, String listenerId) {
            this.topic = topic;
            this.listenerId = listenerId;
        }

        private void close() {
            try {
                topic.removeListener(TOPIC, listenerId);
            } catch (RuntimeException e) {
                LOGGER.debug("The listener of the cluster could not be removed", e);
            }
        }
    }
}
