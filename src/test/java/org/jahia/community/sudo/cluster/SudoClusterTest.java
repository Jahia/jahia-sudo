package org.jahia.community.sudo.cluster;

import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.services.hazelcast.HazelcastTopic;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class SudoClusterTest {

    private FakeTopic topic;
    private AuditTrail audit;
    private List<ClusterMessage> received;

    @Before
    public void setUp() {
        topic = new FakeTopic();
        audit = AuditTrail.open();
        received = new ArrayList<>();
    }

    @After
    public void tearDown() {
        audit.close();
    }

    private ClusterListener recorder() {
        return received::add;
    }

    @Test
    public void onASingleServerItSendsNothingAndSaysNothing() {
        SudoCluster single = new SudoCluster();
        single.setRole(FakeTopic.role(null, true));
        single.subscribe(recorder());

        single.publish(ClusterMessage.sync("node-a"));

        assertFalse(single.isActive());
        assertTrue(single.isProcessingServer());
        assertNull(single.nodeId());
        assertEquals(List.of(), audit.lines());
    }

    @Test
    public void aTopicWithoutANodeIdentifierIsNotACluster() {
        SudoCluster cluster = new SudoCluster();
        cluster.setRole(FakeTopic.role(null, true));
        cluster.bindTopic(topic);

        cluster.publish(ClusterMessage.sync("node-a"));

        assertFalse(cluster.isActive());
        assertEquals(List.of(), topic.sent());
        assertEquals("a single server does not even listen", 0, topic.listenerCount());
        assertEquals(List.of(), audit.lines());
    }

    @Test
    public void aMessageOfOneNodeReachesTheOtherNodeOnly() {
        SudoCluster nodeA = topic.node("node-a", true);
        SudoCluster nodeB = topic.node("node-b", false);
        List<ClusterMessage> onA = new ArrayList<>();
        nodeA.subscribe(onA::add);
        nodeB.subscribe(recorder());

        nodeA.publish(ClusterMessage.epoch("node-a", 7L, EpochReason.REVOKE));

        assertEquals(1, received.size());
        assertEquals(7L, received.get(0).getEpoch());
        assertEquals("the sender ignores its own message", List.of(), onA);
    }

    @Test
    public void tellsAListenerWhenItCanTalkToTheCluster() {
        AtomicInteger connected = new AtomicInteger();
        SudoCluster cluster = new SudoCluster();
        cluster.setRole(FakeTopic.role("node-a", true));
        cluster.subscribe(new CountingListener(connected));

        assertEquals("not yet", 0, connected.get());
        cluster.bindTopic(topic);
        assertEquals(1, connected.get());

        cluster.subscribe(new CountingListener(connected));
        assertEquals("a listener that comes later is told at once", 2, connected.get());
    }

    @Test
    public void stopsListeningWhenTheTopicGoesAway() {
        SudoCluster cluster = topic.node("node-a", true);
        assertEquals(1, topic.listenerCount());

        cluster.unbindTopic(topic);

        assertEquals(0, topic.listenerCount());
        assertFalse(cluster.isActive());
    }

    @Test
    public void anUnsubscribedListenerHearsNothingMore() {
        topic.node("node-a", true);
        SudoCluster nodeB = topic.node("node-b", false);
        Runnable stop = nodeB.subscribe(recorder());

        stop.run();
        topic.deliver(ClusterMessage.sync("node-a").encode());

        assertEquals(List.of(), received);
    }

    @Test
    public void ignoresAMalformedMessageWithOneWarningAMinute() {
        SudoCluster cluster = topic.node("node-b", false);
        cluster.subscribe(recorder());

        topic.deliver("sudo1;kind=grant;node=node-a;target=root");
        topic.deliver(12345L);
        topic.deliver("sudo1;kind=epoch;node=node-a;epoch=abc;reason=revoke");

        assertEquals(List.of(), received);
        assertEquals(List.of("WARN sudo: CLUSTER_MESSAGE_IGNORED reason=UNKNOWN_KIND count=1"), audit.lines());
    }

    @Test
    public void countsTheMessagesThatItIgnoredSinceTheLastWarning() {
        long[] now = {0L};
        IgnoredMessages ignored = new IgnoredMessages(() -> now[0]);

        ignored.ignored("BAD_FIELD");
        ignored.ignored("BAD_FIELD");
        ignored.ignored("TOO_LONG");
        now[0] += IgnoredMessages.WARNING_INTERVAL_MILLIS;
        ignored.ignored("NOT_TEXT");

        assertEquals(List.of("WARN sudo: CLUSTER_MESSAGE_IGNORED reason=BAD_FIELD count=1",
                "WARN sudo: CLUSTER_MESSAGE_IGNORED reason=NOT_TEXT count=3 reasons=BAD_FIELD:1,NOT_TEXT:1,TOO_LONG:1"),
                audit.lines());
    }

    @Test
    public void countsABoundedNumberOfReasons() {
        long[] now = {0L};
        IgnoredMessages ignored = new IgnoredMessages(() -> now[0]);
        ignored.ignored("FIRST");

        for (int i = 0; i < IgnoredMessages.MAX_REASONS + 5; i++) {
            ignored.ignored("R" + (char) ('A' + i));
        }
        now[0] += IgnoredMessages.WARNING_INTERVAL_MILLIS;
        ignored.ignored("RA");

        String last = audit.lines().get(1);
        assertTrue(last, last.startsWith("WARN sudo: CLUSTER_MESSAGE_IGNORED reason=RA count="
                + (IgnoredMessages.MAX_REASONS + 6) + " reasons=OTHER:5,RA:2,RB:1,"));
        assertEquals(last, IgnoredMessages.MAX_REASONS + 1, last.substring(last.indexOf("reasons=")).split(",").length);
    }

    @Test
    public void aListenerThatFailsDoesNotStopTheOthers() {
        topic.node("node-a", true);
        SudoCluster nodeB = topic.node("node-b", false);
        nodeB.subscribe(message -> {
            throw new IllegalStateException("broken listener");
        });
        nodeB.subscribe(recorder());

        topic.deliver(ClusterMessage.sync("node-a").encode());

        assertEquals(1, received.size());
    }

    @Test
    public void auditsAMessageThatCannotLeave() {
        SudoCluster cluster = topic.node("node-a", true);
        topic.failSends();

        cluster.publish(ClusterMessage.epoch("node-a", 3L, EpochReason.REVOKE));

        // The node fails closed at once; it says that it cannot send only once the failures last.
        assertEquals(List.of("WARN sudo: CLUSTER_SEND_FAILED kind=epoch reason=IllegalStateException"), audit.lines());
        assertFalse(cluster.allowsElevations());
    }

    @Test
    public void auditsATopicThatRefusesTheListener() {
        HazelcastTopic broken = mock(HazelcastTopic.class);
        when(broken.addListener(anyString(), any())).thenThrow(new IllegalStateException("not active"));
        SudoCluster cluster = new SudoCluster();
        cluster.setRole(FakeTopic.role("node-a", true));

        cluster.bindTopic(broken);

        assertFalse(cluster.isActive());
        assertEquals(List.of("WARN sudo: CLUSTER_UNAVAILABLE reason=IllegalStateException every elevation is suspended on this node until it hears the other nodes again"),
                audit.lines());
    }

    @Test
    public void aSecondTopicReplacesTheFirstOne() {
        FakeTopic other = new FakeTopic();
        SudoCluster cluster = topic.node("node-a", true);

        cluster.bindTopic(other);
        cluster.unbindTopic(topic);

        assertEquals(0, topic.listenerCount());
        assertEquals(1, other.listenerCount());
        assertTrue(cluster.isActive());
    }

    @Test
    public void reportsAMessageThatAListenerRefuses() {
        SudoCluster cluster = topic.node("node-a", true);

        cluster.reportIgnored("EPOCH_IN_THE_FUTURE");

        assertEquals(List.of("WARN sudo: CLUSTER_MESSAGE_IGNORED reason=EPOCH_IN_THE_FUTURE count=1"), audit.lines());
    }

    /** Counts the times that it was told that the cluster is there. */
    private static final class CountingListener implements ClusterListener {
        private final AtomicInteger connected;

        private CountingListener(AtomicInteger connected) {
            this.connected = connected;
        }

        @Override
        public void onMessage(ClusterMessage message) {
            // not read here
        }

        @Override
        public void onConnected() {
            connected.incrementAndGet();
        }
    }

    @Test
    public void aClusterNodeWithAnIdentifierThatAMessageCannotCarryIsAWarning() {
        SudoCluster cluster = new SudoCluster();
        cluster.setRole(FakeTopic.role("node with spaces", false));

        cluster.bindTopic(topic);

        assertTrue(cluster.isClusterOn());
        assertFalse(cluster.isActive());
        assertEquals(0, topic.listenerCount());
        assertEquals(List.of("WARN sudo: CLUSTER_UNAVAILABLE reason=INVALID_NODE_ID every elevation is suspended on this node until it hears the other nodes again"), audit.lines());
    }

    @Test
    public void tellsWhetherAMessageLeft() {
        SudoCluster cluster = topic.node("node-a", true);

        assertTrue(cluster.publish(ClusterMessage.sync("node-a")));
        topic.failSends();
        assertFalse(cluster.publish(ClusterMessage.sync("node-a")));
    }
}
