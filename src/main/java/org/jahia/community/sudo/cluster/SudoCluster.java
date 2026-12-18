package org.jahia.community.sudo.cluster;

import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.services.hazelcast.HazelcastTopic;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The messages between the nodes of a cluster, on a topic of the Hazelcast of Jahia.
 * <p>
 * The clustering bundle of Jahia gives the topic service only when the cluster is on. Without it,
 * as on a single server, this component sends nothing and logs nothing: the module behaves as on
 * a single server. A message of this node comes back to it from the topic, and is ignored.
 * <p>
 * Each message that comes from the cluster is input: it is checked before any listener reads it,
 * and a message that is not valid is ignored, with an audit warning at most once a minute.
 */
@Component(service = SudoCluster.class, immediate = true)
public class SudoCluster {

    /** The name of the topic, shared by every node that runs the module. */
    static final String TOPIC = "org.jahia.community.sudo";

    private static final Logger LOGGER = LoggerFactory.getLogger(SudoCluster.class);

    private final List<ClusterListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicReference<Connection> connection = new AtomicReference<>();
    private final AtomicReference<ClusterRole> role = new AtomicReference<>(ClusterRole.ofThisServer());
    private final IgnoredMessages ignored = new IgnoredMessages(System::currentTimeMillis);

    /** Replaces the role of this server; for tests. */
    public void setRole(ClusterRole clusterRole) {
        role.set(clusterRole);
    }

    /** The topic service of the clustering bundle, when the cluster is on. */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    public void bindTopic(HazelcastTopic topic) {
        if (!role.get().isClusterOn()) {
            // A single server: there is no other node to listen to, and nothing to say about it.
            LOGGER.debug("The cluster is off: the sudo module sends no message");
            return;
        }
        if (!MessageFields.isNode(nodeId())) {
            LOGGER.warn("The cluster is on, but its node identifier (cluster.node.serverId) cannot name this node in"
                    + " a message: the sudo module tells the other nodes nothing");
            SudoAudit.warn("sudo: CLUSTER_UNAVAILABLE reason=INVALID_NODE_ID");
            return;
        }
        String listenerId;
        try {
            listenerId = topic.addListener(TOPIC, this::receive);
        } catch (RuntimeException e) {
            LOGGER.warn("The sudo module cannot listen to the other nodes of the cluster", e);
            SudoAudit.warn("sudo: CLUSTER_UNAVAILABLE reason={}", e.getClass().getSimpleName());
            return;
        }
        Connection previous = connection.getAndSet(new Connection(topic, listenerId));
        if (previous != null) {
            previous.close();
        }
        if (isActive()) {
            listeners.forEach(SudoCluster::connected);
        }
    }

    public void unbindTopic(HazelcastTopic topic) {
        Connection current = connection.get();
        if (current != null && current.topic == topic && connection.compareAndSet(current, null)) {
            current.close();
        }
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

    /**
     * Listens to the messages of the other nodes.
     *
     * @return what stops the listening
     */
    public Runnable subscribe(ClusterListener listener) {
        listeners.add(listener);
        if (isActive()) {
            connected(listener);
        }
        return () -> listeners.remove(listener);
    }

    /** @return true when Jahia runs in a cluster, even when this node cannot talk to the others */
    public boolean isClusterOn() {
        return role.get().isClusterOn();
    }

    /**
     * Sends a message to the other nodes. It does nothing on a single server. A failure is audited:
     * the other nodes do not learn the fact, and the audit says so.
     *
     * @return true if the message left for the other nodes
     */
    public boolean publish(ClusterMessage message) {
        Connection current = connection.get();
        if (current == null || !isActive()) {
            return false;
        }
        try {
            current.topic.send(TOPIC, message.encode());
            return true;
        } catch (RuntimeException e) {
            LOGGER.debug("The message could not be sent to the cluster", e);
            SudoAudit.warn("sudo: CLUSTER_SEND_FAILED kind={} reason={}", message.getKind().label(),
                    e.getClass().getSimpleName());
            return false;
        }
    }

    /** A message that a listener refuses after reading it, such as an epoch far in the future. */
    public void reportIgnored(String reason) {
        ignored.ignored(reason);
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
        for (ClusterListener listener : listeners) {
            try {
                listener.onMessage(message);
            } catch (RuntimeException e) {
                LOGGER.warn("A message of the cluster could not be applied", e);
            }
        }
    }

    private static void connected(ClusterListener listener) {
        try {
            listener.onConnected();
        } catch (RuntimeException e) {
            LOGGER.warn("A component of the sudo module failed when the cluster connected", e);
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
