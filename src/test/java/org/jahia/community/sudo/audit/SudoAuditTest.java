package org.jahia.community.sudo.audit;

import org.apache.logging.log4j.Level;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SudoAuditTest {

    private AuditTrail trail;

    @Before
    public void readTheAuditTrail() {
        trail = AuditTrail.open();
    }

    @After
    public void leaveTheAuditTrail() {
        trail.close();
    }

    @Test
    public void keepsAnOrdinaryValue() {
        assertEquals("alice", SudoAudit.clean("alice"));
        assertEquals("/sites/acme/users/bob", SudoAudit.clean("/sites/acme/users/bob"));
    }

    @Test
    public void showsAMissingValueAsADash() {
        assertEquals("-", SudoAudit.clean(null));
    }

    @Test
    public void replacesEveryCharacterThatCouldForgeALogLine() {
        assertEquals("a__b_c_", SudoAudit.clean("a\r\nb\tc\u0000"));
    }

    @Test
    public void replacesTheUnicodeLineSeparatorsThatSomeLogViewersBreakOn() {
        assertEquals("a_b_c_d", SudoAudit.clean("a\u2028b\u2029c\u0085d"));
    }

    @Test
    public void replacesTheCharactersThatReorderOrHideText() {
        assertEquals("a_b_c_d_e_f_g", SudoAudit.clean("a\u202Eb\u2066c\u200Bd\u200Fe\uFEFFf\u2069g"));
        assertEquals("a_b", SudoAudit.clean("a\uDB40\uDC01b"));
        assertEquals("\u00e9lodie \u5f20\u4f1f", SudoAudit.clean("\u00e9lodie \u5f20\u4f1f"));
    }

    @Test
    public void cutsAValueThatIsTooLong() {
        assertEquals(200, SudoAudit.clean("x".repeat(5000)).length());
    }

    @Test
    public void writesAnEntryAtEachOfItsThreeLevels() {
        SudoAudit.info("sudo: GRANTED user={}", "alice");
        SudoAudit.warn("sudo: REFUSED user={}", "bob");
        SudoAudit.error("sudo: SESSION_INVALIDATED user={}", "carol");

        assertEquals(List.of("INFO sudo: GRANTED user=alice", "WARN sudo: REFUSED user=bob",
                "ERROR sudo: SESSION_INVALIDATED user=carol"), trail.lines());
    }

    @Test
    public void usesOneLoggerWithAFixedName() {
        SudoAudit.info("sudo: GRANTED user={}", "alice");
        SudoAudit.warn("sudo: REFUSED user={}", "bob");
        SudoAudit.error("sudo: SESSION_INVALIDATED user={}", "carol");

        assertEquals(List.of(AuditTrail.LOGGER_NAME, AuditTrail.LOGGER_NAME, AuditTrail.LOGGER_NAME),
                trail.loggerNames());
    }

    @Test
    public void cleansEveryValueOfAnEntry() {
        SudoAudit.info("sudo: REQUEST user={} uri={}", "al\r\nice", "/cms\u2028/render");
        SudoAudit.warn("sudo: REFUSED user={} target={} ip={}", "bo\tb", null, "203.0.113.7");
        SudoAudit.error("sudo: SESSION_INVALIDATED user={}", "carol\u0000");

        assertEquals(List.of("INFO sudo: REQUEST user=al__ice uri=/cms_/render",
                "WARN sudo: REFUSED user=bo_b target=- ip=203.0.113.7",
                "ERROR sudo: SESSION_INVALIDATED user=carol_"), trail.lines());
    }

    @Test
    public void writesAValueThatIsNotATextAsItsText() {
        SudoAudit.info("sudo: GRANTED seconds={} unit={}", 900, TimeUnit.SECONDS);

        assertEquals(List.of("INFO sudo: GRANTED seconds=900 unit=SECONDS"), trail.lines());
    }

    @Test
    public void writesAnEntryThatHasNoValue() {
        SudoAudit.warn("sudo: REVOKED_ALL every elevation granted by this node is ended");

        assertEquals(List.of("WARN sudo: REVOKED_ALL every elevation granted by this node is ended"), trail.lines());
    }

    @Test
    public void writesNothingAtALevelThatIsSwitchedOff() {
        trail.setLevel(Level.OFF);

        SudoAudit.info("sudo: GRANTED user={}", "alice");
        SudoAudit.warn("sudo: REFUSED user={}", "bob");
        SudoAudit.error("sudo: SESSION_INVALIDATED user={}", "carol");

        assertTrue(trail.lines().isEmpty());
    }

    @Test
    public void aShortListIsWrittenWhole() {
        assertEquals("[a, b]", SudoAudit.list(List.of("a", "b")));
        assertEquals("[]", SudoAudit.list(List.of()));
    }

    @Test
    public void aLongListSaysHowManyItemsItLeavesOutAndIsNeverCutSilently() {
        List<String> keys = new java.util.ArrayList<>();
        for (int i = 0; i < 30; i++) {
            keys.add("rule.platform-emergency-access-" + i + ".users");
        }

        String list = SudoAudit.list(keys);

        assertTrue(list, list.length() <= 200);
        assertTrue(list, list.startsWith("[rule.platform-emergency-access-0.users, "));
        int shown = list.split(", ").length - 1;
        assertTrue(list, list.endsWith(", (+" + (30 - shown) + " more)]"));
        assertEquals(list, SudoAudit.clean(list));
    }

    @Test
    public void anItemThatIsLongerThanTheLineIsCountedNotCut() {
        assertEquals("[(+1 more)]", SudoAudit.list(List.of("x".repeat(500))));
    }
}
