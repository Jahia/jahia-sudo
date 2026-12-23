package org.jahia.community.sudo.admin;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UnannouncedChangesTest {

    private final UnannouncedChanges waiting = new UnannouncedChanges();

    private static ConfigChange change(String value) {
        return ConfigChange.of(Map.of(), Map.of("elevation.durationSeconds", value), ConfigChange.Origin.FILE, null, 1L);
    }

    @Test
    public void aChangeWaitsUntilItsAnnouncementClaimsIt() {
        ConfigChange change = change("60");
        assertEquals(List.of(), waiting.hold("r1", change));

        assertEquals(Optional.of(change), waiting.claim("r1"));
        assertEquals(Optional.empty(), waiting.claim("r1"));
        assertFalse("claimed, it does not leave a second time", waiting.release("r1", change));
    }

    @Test
    public void aChangeLeavesAtTheEndOfItsWaitOnce() {
        ConfigChange change = change("60");
        waiting.hold("r1", change);

        assertTrue(waiting.release("r1", change));
        assertFalse(waiting.release("r1", change));
    }

    @Test
    public void aSecondChangeWithTheSameRevisionLetsTheFirstOneLeave() {
        ConfigChange first = change("60");
        ConfigChange second = change("60");
        waiting.hold("r1", first);

        assertEquals(List.of(first), waiting.hold("r1", second));
        assertFalse("its end of wait does not release the second change", waiting.release("r1", first));
        assertTrue(waiting.release("r1", second));
    }

    @Test
    public void theOldestChangeLeavesWhenTooManyWait() {
        ConfigChange oldest = change("0");
        waiting.hold("r0", oldest);
        for (int i = 1; i < UnannouncedChanges.MAX_WAITING; i++) {
            assertEquals(List.of(), waiting.hold("r" + i, change(String.valueOf(i))));
        }

        assertEquals(List.of(oldest), waiting.hold("rx", change("x")));
    }

    @Test
    public void everyChangeLeavesWhenTheModuleStops() {
        ConfigChange first = change("60");
        ConfigChange second = change("120");
        waiting.hold("r1", first);
        waiting.hold("r2", second);

        assertEquals(List.of(first, second), waiting.releaseAll());
        assertEquals(List.of(), waiting.releaseAll());
    }

    @Test
    public void theWaitIsShorterThanTheBurstOfTheMail() {
        assertTrue(UnannouncedChanges.PAIRING_MILLIS < ChangeNotifier.BURST_MILLIS);
    }
}
