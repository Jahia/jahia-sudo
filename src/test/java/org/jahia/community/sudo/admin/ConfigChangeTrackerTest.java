package org.jahia.community.sudo.admin;

import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ConfigChangeTrackerTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private ConfigChangeTracker tracker;

    private static Map<String, String> of(String... keysAndValues) {
        Map<String, String> map = new TreeMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    @Before
    public void setUp() {
        tracker = new ConfigChangeTracker(now::get);
        tracker.start(of("enabled", "true", "elevation.durationSeconds", "900"));
    }

    @Test
    public void listsTheKeysThatChangedWithTheirOldAndNewValues() {
        ConfigChange change = tracker.update(of("enabled", "true", "elevation.durationSeconds", "600",
                "rule.a.users", "bob"));

        assertEquals(List.of("elevation.durationSeconds", "rule.a.users"), change.getKeys());
        KeyChange duration = change.getChanges().get(0);
        assertEquals("900", duration.getOldValue());
        assertEquals("600", duration.getNewValue());
        assertNull("the rule was not set before", change.getChanges().get(1).getOldValue());
        assertEquals(now.get(), change.getTime());
    }

    @Test
    public void aChangeOfAKeyThatTheModuleDoesNotReadIsNoChange() {
        ConfigChange change = tracker.update(of("enabled", " true ", "elevation.durationSeconds", "900",
                "e2e.update", "123", "felix.fileinstall.filename", "file:/x.cfg"));

        assertTrue(change.isEmpty());
    }

    @Test
    public void anEmptyValueOfAKeyThatTheModuleReadsIsAChange() {
        // The module refuses an empty value, and uses the default of a key that is not there.
        ConfigChange change = tracker.update(of("enabled", "true", "elevation.durationSeconds", "900",
                "rootLogin.clientIpHeader", ""));

        assertEquals(List.of("rootLogin.clientIpHeader"), change.getKeys());
        assertNull(change.getChanges().get(0).getOldValue());
        assertEquals("", change.getChanges().get(0).getNewValue());
    }

    @Test
    public void aChangeThatThePageAnnouncedComesFromThePageAndItsUser() {
        Map<String, String> saved = of("enabled", "false", "elevation.durationSeconds", "900");
        tracker.expect(ConfigProperties.revision(saved), "alice", "192.0.2.10");

        ConfigChange change = tracker.update(saved);

        assertEquals(ConfigChange.Origin.PAGE, change.getOrigin());
        assertEquals("alice", change.getUser());
    }

    @Test
    public void anyOtherChangeComesFromTheFileWithNoAuthor() {
        tracker.expect(ConfigProperties.revision(of("enabled", "false")), "alice", "192.0.2.10");

        ConfigChange change = tracker.update(of("enabled", "true", "elevation.durationSeconds", "300"));

        assertEquals(ConfigChange.Origin.FILE, change.getOrigin());
        assertNull(change.getUser());
    }

    @Test
    public void anAnnouncementCountsOnce() {
        Map<String, String> saved = of("enabled", "false");
        tracker.expect(ConfigProperties.revision(saved), "alice", "192.0.2.10");
        tracker.update(saved);
        tracker.update(of("enabled", "true"));

        ConfigChange again = tracker.update(saved);

        assertEquals(ConfigChange.Origin.FILE, again.getOrigin());
    }

    @Test
    public void twoSavesThatWaitAtTheSameTimeKeepTheirOwnUsers() {
        Map<String, String> first = of("enabled", "false");
        Map<String, String> second = of("enabled", "false", "elevation.maxAttempts", "5");
        tracker.expect(ConfigProperties.revision(first), "alice", "192.0.2.10");
        tracker.expect(ConfigProperties.revision(second), "bob", "192.0.2.10");

        ConfigChange firstChange = tracker.update(first);
        ConfigChange secondChange = tracker.update(second);

        assertEquals("alice", firstChange.getUser());
        assertEquals("bob", secondChange.getUser());
        assertEquals(ConfigChange.Origin.PAGE, secondChange.getOrigin());
    }

    @Test
    public void anAnnouncementThatIsTooOldCountsNoMore() {
        Map<String, String> saved = of("enabled", "false");
        tracker.expect(ConfigProperties.revision(saved), "alice", "192.0.2.10");
        now.addAndGet(ConfigChangeTracker.PENDING_PATIENCE_MILLIS + 1);

        assertEquals(ConfigChange.Origin.FILE, tracker.update(saved).getOrigin());
    }

    @Test
    public void aForgottenAnnouncementCountsNoMore() {
        Map<String, String> saved = of("enabled", "false");
        String revision = ConfigProperties.revision(saved);
        tracker.expect(revision, "alice", "192.0.2.10");
        tracker.forget(revision);

        assertEquals(ConfigChange.Origin.FILE, tracker.update(saved).getOrigin());
    }

    @Test
    public void waitsForTheRevisionThatTheModuleReads() throws InterruptedException {
        Map<String, String> saved = of("enabled", "false");
        String revision = ConfigProperties.revision(saved);

        assertFalse(tracker.awaitRevision(revision, 10L));
        tracker.update(saved);
        assertTrue(tracker.awaitRevision(revision, 10L));
    }

    @Test
    public void turningTheNotificationsOffSendsALastMailAndThenNone() {
        ConfigChange off = tracker.update(of("enabled", "true", "notification.configChange", "false"));
        assertTrue(off.isToNotify());
        assertTrue(off.isLastNotification());

        ConfigChange whileOff = tracker.update(of("enabled", "false", "notification.configChange", "false"));
        assertFalse(whileOff.isToNotify());

        ConfigChange on = tracker.update(of("enabled", "false", "notification.configChange", "true"));
        assertTrue(on.isToNotify());
        assertFalse(on.isLastNotification());
    }

    @Test
    public void aSaveThatAnotherNodeAnnouncedIsAChangeOfTheClusterWithItsAuthorAndItsNode() {
        Map<String, String> saved = of("enabled", "false", "elevation.durationSeconds", "900");
        tracker.expectFromCluster(ConfigProperties.revision(saved), "jane", "node-b");

        ConfigChange change = tracker.update(saved);

        assertEquals(ConfigChange.Origin.CLUSTER, change.getOrigin());
        assertEquals("jane", change.getUser());
        assertEquals("node-b", change.getNode());
    }

    @Test
    public void aSaveOfThePageWhileTheFirstFileIsAwaitedIsASaveAndTheNextFileIsAChange() {
        ConfigChangeTracker fresh = new ConfigChangeTracker(now::get);
        fresh.start(of());
        fresh.startedWithoutConfiguration();
        Map<String, String> saved = of("enabled", "true", "elevation.durationSeconds", "600");
        fresh.expect(ConfigProperties.revision(saved), "alice", "192.0.2.10");

        ConfigChange save = fresh.update(saved);
        ConfigChange next = fresh.update(of("enabled", "true", "elevation.durationSeconds", "300"));

        assertEquals(ConfigChange.Origin.PAGE, save.getOrigin());
        assertEquals("alice", save.getUser());
        assertFalse(save.isEmpty());
        assertEquals(ConfigChange.Origin.FILE, next.getOrigin());
        assertEquals(List.of("elevation.durationSeconds"), next.getKeys());
    }

    @Test
    public void aSaveOfThisNodeHasNoNode() {
        Map<String, String> saved = of("enabled", "false", "elevation.durationSeconds", "900");
        tracker.expect(ConfigProperties.revision(saved), "jane", "192.0.2.10");

        ConfigChange change = tracker.update(saved);

        assertEquals(ConfigChange.Origin.PAGE, change.getOrigin());
        assertNull(change.getNode());
    }

    @Test
    public void aChangeThatWaitedForItsAnnouncementTakesTheAuthorAndTheNode() {
        ConfigChange file = tracker.update(of("enabled", "false", "elevation.durationSeconds", "900"));

        ConfigChange attributed = file.fromCluster("jane", "node-b");

        assertEquals(ConfigChange.Origin.FILE, file.getOrigin());
        assertEquals(ConfigChange.Origin.CLUSTER, attributed.getOrigin());
        assertEquals("jane", attributed.getUser());
        assertEquals("node-b", attributed.getNode());
        assertEquals(file.getKeys(), attributed.getKeys());
        assertEquals(file.getTime(), attributed.getTime());
    }
}
