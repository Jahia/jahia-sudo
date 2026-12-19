package org.jahia.community.sudo.cluster;

import org.jahia.services.hazelcast.HazelcastTopic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * The topic service of the clustering bundle, in memory, for the tests: a message reaches every
 * listener of its topic at once, the one of the sender too, as with Hazelcast. Several nodes of a
 * test share one instance. Not thread-safe: the tests send from one thread.
 */
public final class FakeTopic implements HazelcastTopic {

    private final Map<String, Map<String, MessageListener<Object>>> listeners = new LinkedHashMap<>();
    private final List<Object> sent = new ArrayList<>();
    private int nextId;
    private boolean failing;
    private boolean holding;
    private final List<Object> held = new ArrayList<>();

    /** The next sends fail, as when Hazelcast stops. */
    public void failSends() {
        failing = true;
    }

    /** The sends work again, as when Hazelcast comes back. */
    public void healSends() {
        failing = false;
    }

    /** The next messages wait until {@link #deliverHeld()}: a message of the cluster takes some time. */
    public void hold() {
        holding = true;
    }

    /** Delivers the messages that waited, in their order, and stops holding. */
    public void deliverHeld() {
        holding = false;
        List<Object> waiting = new ArrayList<>(held);
        held.clear();
        waiting.forEach(this::deliver);
    }

    /** Loses the messages that waited, as a node that was cut off, and stops holding. */
    public void dropHeld() {
        holding = false;
        held.clear();
    }

    /** Delivers a text that a node of the cluster could send, valid or not. */
    public void deliver(Object message) {
        new ArrayList<>(listeners.getOrDefault(SudoCluster.TOPIC, Map.of()).values())
                .forEach(listener -> listener.onMessage(message));
    }

    /** @return every message that a node sent, oldest first */
    public List<Object> sent() {
        return Collections.unmodifiableList(sent);
    }

    /** @return the number of listeners of the topic of the module */
    public int listenerCount() {
        return listeners.getOrDefault(SudoCluster.TOPIC, Map.of()).size();
    }

    @Override
    public void send(String topic, Object message) {
        if (failing) {
            throw new IllegalStateException("Hazelcast instance is not active");
        }
        sent.add(message);
        if (holding) {
            held.add(message);
        } else {
            deliver(message);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> String addListener(String topic, MessageListener<T> listener) {
        String id = "listener-" + nextId++;
        listeners.computeIfAbsent(topic, key -> new LinkedHashMap<>()).put(id, (MessageListener<Object>) listener);
        return id;
    }

    @Override
    public void removeListener(String topic, String id) {
        listeners.getOrDefault(topic, new LinkedHashMap<>()).remove(id);
    }

    /** @return a role of a node of a cluster */
    public static ClusterRole role(String nodeId, boolean processing) {
        return new ClusterRole() {
            @Override
            public String nodeId() {
                return nodeId;
            }

            @Override
            public boolean isProcessingServer() {
                return processing;
            }
        };
    }

    /** @return a node of a cluster that listens to this topic */
    public SudoCluster node(String nodeId, boolean processing) {
        return node(nodeId, processing, System::currentTimeMillis);
    }

    /** @return a node of a cluster that listens to this topic, with the clock of the test */
    public SudoCluster node(String nodeId, boolean processing, LongSupplier clock) {
        SudoCluster cluster = new SudoCluster();
        cluster.setClock(clock);
        cluster.setRole(role(nodeId, processing));
        cluster.bindTopic(this);
        return cluster;
    }
}
