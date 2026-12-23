package org.jahia.community.sudo.cluster;

import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.services.hazelcast.HazelcastTopic;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * When a node of a cluster may honour elevations: only once it can hear the revocations of the
 * other nodes. A node that cannot listen or send fails closed.
 */
public class ClusterStateTest {

    private static final String SUSPENDED = " every elevation is suspended on this node until it hears the other"
            + " nodes again";

    private long now;
    private FakeTopic topic;
    private AuditTrail audit;

    @Before
    public void setUp() {
        now = 1_000_000L;
        topic = new FakeTopic();
        audit = AuditTrail.open();
    }

    @After
    public void tearDown() {
        audit.close();
    }

    private SudoCluster unbound(String nodeId) {
        SudoCluster cluster = new SudoCluster();
        cluster.setClock(() -> now);
        cluster.setRole(FakeTopic.role(nodeId, true));
        return cluster;
    }

    /** Merges the epochs of the other nodes, as the elevations of the module do. */
    private static ClusterListener reader() {
        return new ClusterListener() {
            @Override
            public void onMessage(ClusterMessage message) {
                // the merge is not tested here
            }

            @Override
            public boolean readsEpochs() {
                return true;
            }
        };
    }

    /** @return a node whose module reads the epochs of the others */
    private SudoCluster started(String nodeId) {
        SudoCluster node = topic.node(nodeId, true, () -> now);
        node.subscribe(reader());
        return node;
    }

    /** Answers a question of a node that starts, as the module of another node does. */
    private static ClusterListener answering(SudoCluster cluster) {
        return message -> {
            if (message.getKind() == MessageKind.SYNC) {
                cluster.publish(ClusterMessage.epoch(cluster.nodeId(), 5L, EpochReason.SYNC));
            }
        };
    }

    @Test
    public void anEpochThatNoListenerMergesDoesNotLetTheNodeHonourElevations() {
        SudoCluster other = topic.node("node-b", false, () -> now);
        SudoCluster node = topic.node("node-a", true, () -> now);

        topic.deliver(ClusterMessage.epoch("node-b", 5L, EpochReason.SYNC).encode());

        assertFalse(node.allowsElevations());
        assertTrue(other.isActive());
    }

    @Test
    public void aSingleServerAlwaysHonoursElevations() {
        SudoCluster single = unbound(null);

        assertEquals(ClusterState.SINGLE_SERVER, single.state());
        assertTrue(single.allowsElevations());
    }

    @Test
    public void aNodeHonoursNothingBeforeItHeardAnotherNode() {
        SudoCluster other = topic.node("node-b", false, () -> now);
        other.subscribe(answering(other));
        topic.hold();

        SudoCluster starting = started("node-a");

        assertEquals(ClusterState.STARTING, starting.state());
        assertFalse(starting.allowsElevations());
        topic.deliverHeld();
        assertEquals("the other node answered its question", ClusterState.READY, starting.state());
        assertTrue(starting.allowsElevations());
        assertEquals("a normal start is no event", List.of(), audit.lines());
    }

    @Test
    public void aNodeAloneInTheClusterStartsAfterABoundedWait() {
        SudoCluster alone = topic.node("node-a", true, () -> now);

        now += SudoCluster.SYNC_WAIT_MILLIS - 1L;
        alone.tick();
        assertFalse(alone.allowsElevations());

        now += 1L;
        alone.tick();
        assertTrue(alone.allowsElevations());
    }

    @Test
    public void theBoundedWaitIsLongerThanTheTimerOfTheOtherNodes() {
        // A node that misses the answers still hears the timer of a node that runs before it starts alone.
        assertTrue(SudoCluster.SYNC_WAIT_MILLIS > SudoCluster.HEARTBEAT_MILLIS);
    }

    @Test
    public void aNodeWithoutTheTopicServiceFailsClosedAfterABoundedWaitWithOneAuditLine() {
        SudoCluster waiting = unbound("node-a");

        now += SudoCluster.TOPIC_WAIT_MILLIS - 1L;
        waiting.tick();
        assertEquals(ClusterState.STARTING, waiting.state());
        now += 1L;
        waiting.tick();
        waiting.tick();

        assertEquals(ClusterState.UNAVAILABLE, waiting.state());
        assertFalse(waiting.allowsElevations());
        assertEquals(List.of("WARN sudo: CLUSTER_UNAVAILABLE reason=NO_TOPIC_SERVICE" + SUSPENDED), audit.lines());
    }

    @Test
    public void aNodeWhoseTopicGoesAwayFailsClosedAndComesBackWhenItReturns() {
        SudoCluster other = topic.node("node-b", false, () -> now);
        other.subscribe(answering(other));
        SudoCluster node = started("node-a");
        assertTrue(node.allowsElevations());

        node.unbindTopic(topic);
        assertEquals(ClusterState.UNAVAILABLE, node.state());
        node.bindTopic(topic);

        assertEquals(ClusterState.READY, node.state());
        assertEquals(List.of("WARN sudo: CLUSTER_UNAVAILABLE reason=NO_TOPIC_SERVICE" + SUSPENDED,
                "INFO sudo: CLUSTER_AVAILABLE elevations are honoured again on this node"), audit.lines());
    }

    @Test
    public void aStopOfTheModuleIsNoEvent() {
        SudoCluster node = topic.node("node-a", true, () -> now);

        node.deactivate();
        node.unbindTopic(topic);

        assertEquals(List.of(), audit.lines());
    }

    @Test
    public void aTopicThatRefusesTheListenerFailsClosedAndIsTriedAgain() {
        HazelcastTopic broken = mock(HazelcastTopic.class);
        when(broken.addListener(anyString(), any())).thenThrow(new IllegalStateException("not active"))
                .thenReturn("listener-1");
        SudoCluster node = unbound("node-a");

        node.bindTopic(broken);
        assertEquals(ClusterState.UNAVAILABLE, node.state());
        now += SudoCluster.TICK_MILLIS;
        node.tick();

        assertTrue(node.isActive());
        assertEquals(ClusterState.STARTING, node.state());
    }

    @Test
    public void aMessageThatCannotLeaveFailsClosedUntilAMessageLeavesAgain() {
        SudoCluster other = topic.node("node-b", false, () -> now);
        other.subscribe(answering(other));
        SudoCluster node = started("node-a");
        topic.failSends();

        node.publish(ClusterMessage.epoch("node-a", 3L, EpochReason.REVOKE));
        assertFalse(node.allowsElevations());
        now += SudoCluster.TICK_MILLIS;
        node.tick();
        assertFalse("the question cannot leave either, and the audit does not repeat it", node.allowsElevations());
        assertEquals("a failure that does not last is not yet a node that cannot send", ClusterState.STARTING,
                node.state());

        topic.healSends();
        now += SudoCluster.TICK_MILLIS;
        node.tick();

        assertTrue("the question of the node got an answer", node.allowsElevations());
        assertEquals(List.of("WARN sudo: CLUSTER_SEND_FAILED kind=epoch reason=IllegalStateException",
                "INFO sudo: CLUSTER_AVAILABLE elevations are honoured again on this node"), audit.lines());
    }

    @Test
    public void aMessageThatCannotLeaveForTheGraceMakesTheNodeUnavailable() {
        SudoCluster node = started("node-a");
        topic.failSends();

        node.publish(ClusterMessage.epoch("node-a", 3L, EpochReason.REVOKE));
        for (long waited = 0; waited < SudoCluster.SEND_FAILURE_GRACE_MILLIS; waited += SudoCluster.TICK_MILLIS) {
            assertEquals(ClusterState.STARTING, node.state());
            now += SudoCluster.TICK_MILLIS;
            node.tick();
        }

        assertEquals(ClusterState.UNAVAILABLE, node.state());
        assertEquals(List.of("WARN sudo: CLUSTER_SEND_FAILED kind=epoch reason=IllegalStateException",
                "WARN sudo: CLUSTER_UNAVAILABLE reason=SEND_FAILED" + SUSPENDED), audit.lines());
    }

    @Test
    public void anInvalidNodeIdentifierFailsClosed() {
        SudoCluster node = unbound("node with spaces");

        node.bindTopic(topic);

        assertFalse(node.allowsElevations());
        assertEquals(List.of("WARN sudo: CLUSTER_UNAVAILABLE reason=INVALID_NODE_ID" + SUSPENDED), audit.lines());
    }

    @Test
    public void eachNodeTellsItsListenersToAnnounceOnATimer() {
        SudoCluster node = topic.node("node-a", true, () -> now);
        int[] beats = {0};
        node.subscribe(new ClusterListener() {
            @Override
            public void onMessage(ClusterMessage message) {
                // not read here
            }

            @Override
            public void onHeartbeat() {
                beats[0]++;
            }
        });

        node.tick();
        now += SudoCluster.HEARTBEAT_MILLIS;
        node.tick();
        now += SudoCluster.TICK_MILLIS;
        node.tick();

        assertEquals(1, beats[0]);
    }

    @Test
    public void namesTheNodesThatItHeardRecently() {
        SudoCluster node = topic.node("node-a", true, () -> now);
        topic.deliver(ClusterMessage.sync("node-b").encode());
        now += SudoCluster.NODE_SILENCE_MILLIS / 2;
        topic.deliver(ClusterMessage.sync("node-c").encode());

        assertEquals(Set.of("node-b", "node-c"), node.recentNodes());
        now += SudoCluster.NODE_SILENCE_MILLIS / 2 + 1L;
        assertEquals(Set.of("node-c"), node.recentNodes());
    }

    @Test
    public void keepsABoundedNumberOfNodes() {
        SudoCluster node = topic.node("node-a", true, () -> now);

        for (int i = 0; i < SudoCluster.MAX_NODES + 10; i++) {
            topic.deliver(ClusterMessage.sync("node-" + i).encode());
        }

        assertEquals(SudoCluster.MAX_NODES, node.recentNodes().size());
    }
}
