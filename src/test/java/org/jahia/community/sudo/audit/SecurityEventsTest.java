package org.jahia.community.sudo.audit;

import org.jahia.community.sudo.audit.SecurityEvents.Account;
import org.junit.Before;
import org.junit.Test;
import org.osgi.service.event.EventAdmin;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

public class SecurityEventsTest {

    private static final Account ALICE = new Account("alice", "/users/ab/alice");
    private static final Account ROOT = new Account("root", "/users/root");
    private static final String ADDRESS = "192.0.2.10";

    private long now;
    private PostedEvents posted;
    private SecurityEvents events;

    @Before
    public void setUp() {
        now = 1_000_000L;
        posted = new PostedEvents();
        events = posted.on(() -> now);
    }

    @Test
    public void namesTheUserTheTargetAndTheRuleOfAnElevation() {
        events.elevationStarted(ALICE, ROOT, "admins", "totp", 900L, ADDRESS);

        assertEquals(List.of("SUDO_ELEVATION_STARTED"), posted.types());
        assertEquals(Map.of("actor", "alice", "actorPath", "/users/ab/alice", "target", "root", "targetPath",
                "/users/root", "rule", "admins", "proofType", "totp", "durationSeconds", 900L, "sourceIp", ADDRESS,
                "category", "sudo", "outcome", "success"), posted.last());
    }

    @Test
    public void aWrongProofIsAFailureAndAnyOtherRefusalIsDenied() {
        events.elevationRefused(ALICE, "root", "password", "PROOF_FAILED", true, ADDRESS);
        assertEquals("failure", posted.last().get("outcome"));

        events.elevationRefused(ALICE, "root", "password", "NOT_ALLOWED", false, ADDRESS);
        assertEquals("denied", posted.last().get("outcome"));
        assertEquals("NOT_ALLOWED", posted.last().get("reason"));
    }

    @Test
    public void aRefusalWithNoUserHoldsNothingThatTheCallerTyped() {
        events.elevationRefused(null, "typed target", "typed proof", "NOT_SESSION_AUTHENTICATED", false, ADDRESS);

        assertEquals(Map.of("reason", "NOT_SESSION_AUTHENTICATED", "sourceIp", ADDRESS, "category", "sudo",
                "outcome", "denied"), posted.last());
    }

    @Test
    public void postsTenRefusalsAMinuteAndThenSaysHowManyItLeftOut() {
        for (int i = 0; i < 25; i++) {
            events.elevationRefused(ALICE, "root", "password", "NOT_ALLOWED", false, ADDRESS);
        }
        assertEquals(10, posted.types().size());
        assertFalse(posted.last().containsKey("silencedEvents"));

        now += 60_000L;
        events.elevationRefused(ALICE, "root", "password", "NOT_ALLOWED", false, ADDRESS);

        assertEquals(15L, posted.last().get("silencedEvents"));
    }

    @Test
    public void aFloodOfOneRefusalHidesNoRefusalOfAnotherKindOrOfAnotherUser() {
        for (int i = 0; i < 25; i++) {
            events.elevationRefused(ALICE, "root", "password", "NOT_ALLOWED", false, ADDRESS);
        }

        events.elevationRefused(ALICE, "root", "password", "PROOF_FAILED", true, ADDRESS);
        events.elevationRefused(new Account("bob", "/users/bob"), "root", "password", "NOT_ALLOWED", false, ADDRESS);

        assertEquals(12, posted.types().size());
    }

    @Test
    public void aRefusedLoginOfRootHasALimitForEachAddressAndForTheNode() {
        for (int i = 0; i < 25; i++) {
            events.rootLoginRefused("form", ADDRESS, "127.0.0.1", "POST", "/cms/login");
        }
        assertEquals(10, posted.types().size());

        for (int i = 0; i < 200; i++) {
            events.rootLoginRefused("form", "203.0.113." + i, "127.0.0.1", "POST", "/cms/login");
        }
        assertEquals(SecurityEvents.ROOT_REFUSALS_PER_MINUTE, posted.types().size());
    }

    @Test
    public void aRefusedLoginOfRootGivesTheAddressOfTheContainerWhenTheOtherIsNotKnown() {
        events.rootLoginRefused("basic", null, "127.0.0.1", "GET", "/cms");

        assertEquals(List.of("ROOT_LOGIN_REFUSED"), posted.types());
        assertEquals(Map.of("via", "basic", "sourceIp", "127.0.0.1", "remoteAddress", "127.0.0.1", "method", "GET",
                "path", "/cms", "category", "sudo", "outcome", "denied"), posted.last());
    }

    @Test
    public void aRevocationThatIsNotCompleteIsAFailure() {
        events.allElevationsEnded("EVERY_NODE", true, 1, false);

        assertEquals(List.of("SUDO_ELEVATIONS_REVOKED"), posted.types());
        assertEquals(Map.of("reach", "EVERY_NODE", "kept", true, "silentNodes", 1, "category", "sudo", "outcome",
                "failure"), posted.last());
    }

    @Test
    public void replacesTheCharactersThatCanBreakOrReorderALine() {
        events.elevationRefused(ALICE, "root\r\nforged\u202E", "password", "NOT_ALLOWED", false, ADDRESS);

        assertEquals("root  forged ", posted.last().get("target"));
    }

    @Test
    public void theNameOfAPathIsItsLastPart() {
        events.elevationEnded(null, ALICE, Account.ofPath("/sites/acme/users/ab/bob"), "expired", null);

        assertEquals("bob", posted.last().get("target"));
        assertEquals("/sites/acme/users/ab/bob", posted.last().get("targetPath"));
        assertFalse(posted.last().containsKey("sourceIp"));
    }

    @Test
    public void postsTheEndOfOneElevationOnce() {
        events.elevationEnded("one", ALICE, ROOT, "expired", null);
        events.elevationEnded("one", ALICE, ROOT, "expired", null);
        events.elevationEnded("two", ALICE, ROOT, "expired", null);

        assertEquals(2, posted.types().size());
        assertFalse(posted.last().containsValue("two"));
    }

    @Test
    public void theLimitOfTheNodeKeepsTheCountOfTheLimitOfAnAddress() {
        for (int i = 0; i < 25; i++) {
            events.rootLoginRefused("form", ADDRESS, "127.0.0.1", "POST", "/cms/login");
        }
        now += 60_000L;
        for (int i = 0; i < SecurityEvents.ROOT_REFUSALS_PER_MINUTE; i++) {
            events.rootLoginRefused("form", "203.0.113." + i, "127.0.0.1", "POST", "/cms/login");
        }
        events.rootLoginRefused("form", ADDRESS, "127.0.0.1", "POST", "/cms/login");
        now += 60_000L;
        events.rootLoginRefused("form", ADDRESS, "127.0.0.1", "POST", "/cms/login");

        assertEquals(16L, posted.last().get("silencedEvents"));
    }

    @Test
    public void textsThatAreTooLongToBeAnAddressShareOneLimit() {
        for (int i = 0; i < 25; i++) {
            events.rootLoginRefused("form", "x".repeat(100) + i, "127.0.0.1", "POST", "/cms/login");
        }

        assertEquals(10, posted.types().size());
    }

    @Test
    public void refusedReadsOfTheSettingsHideNoRefusedSave() {
        for (int i = 0; i < 25; i++) {
            events.settingsRefused("alice", "READ", ADDRESS);
        }
        events.settingsRefused("alice", "SAVE", ADDRESS);

        assertEquals("SAVE", posted.last().get("operation"));
    }

    @Test
    public void keepsTheNewBusWhenTheOldOneLeavesAfterwards() {
        SecurityEvents bound = new SecurityEvents();
        PostedEvents old = new PostedEvents();
        bound.setEventAdmin(old);
        bound.setEventAdmin(posted);
        bound.unsetEventAdmin(old);
        bound.elevationEnded(null, ALICE, ROOT, "expired", null);
        assertEquals(1, posted.types().size());

        bound.unsetEventAdmin(posted);
        bound.elevationEnded(null, ALICE, ROOT, "expired", null);
        assertEquals(1, posted.types().size());
    }

    @Test
    public void neverFailsWithNoBusOrWithABusThatFails() {
        new SecurityEvents().elevationEnded(null, ALICE, ROOT, "expired", null);

        EventAdmin broken = mock(EventAdmin.class);
        doThrow(new IllegalStateException("the bus is gone")).when(broken).postEvent(any());
        new SecurityEvents(broken, () -> now).elevationEnded(null, ALICE, ROOT, "expired", null);

        verify(broken).postEvent(any());
    }
}
