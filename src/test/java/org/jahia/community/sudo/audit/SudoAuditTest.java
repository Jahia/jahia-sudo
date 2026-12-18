package org.jahia.community.sudo.audit;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.Property;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SudoAuditTest {

    private static final String AUDIT_LOGGER = "org.jahia.community.sudo.audit";

    private Entries entries;

    @Before
    public void readTheAuditTrail() {
        entries = new Entries();
        entries.start();
        Configurator.setLevel(AUDIT_LOGGER, Level.INFO);
        auditLogger().addAppender(entries);
    }

    @After
    public void leaveTheAuditTrail() {
        auditLogger().removeAppender(entries);
        entries.stop();
        // No level of its own: the logger takes the level of its parent again.
        Configurator.setLevel(AUDIT_LOGGER, (Level) null);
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
    public void cutsAValueThatIsTooLong() {
        assertEquals(200, SudoAudit.clean("x".repeat(5000)).length());
    }

    @Test
    public void writesAnEntryAtEachOfItsThreeLevels() {
        SudoAudit.info("sudo: GRANTED user={}", "alice");
        SudoAudit.warn("sudo: REFUSED user={}", "bob");
        SudoAudit.error("sudo: SESSION_INVALIDATED user={}", "carol");

        assertEquals(List.of("INFO sudo: GRANTED user=alice", "WARN sudo: REFUSED user=bob",
                "ERROR sudo: SESSION_INVALIDATED user=carol"), entries.lines);
    }

    @Test
    public void usesOneLoggerWithAFixedName() {
        SudoAudit.info("sudo: GRANTED user={}", "alice");
        SudoAudit.warn("sudo: REFUSED user={}", "bob");
        SudoAudit.error("sudo: SESSION_INVALIDATED user={}", "carol");

        assertEquals(List.of(AUDIT_LOGGER, AUDIT_LOGGER, AUDIT_LOGGER), entries.loggerNames);
    }

    @Test
    public void cleansEveryValueOfAnEntry() {
        SudoAudit.info("sudo: REQUEST user={} uri={}", "al\r\nice", "/cms\u2028/render");
        SudoAudit.warn("sudo: REFUSED user={} target={} ip={}", "bo\tb", null, "203.0.113.7");
        SudoAudit.error("sudo: SESSION_INVALIDATED user={}", "carol\u0000");

        assertEquals(List.of("INFO sudo: REQUEST user=al__ice uri=/cms_/render",
                "WARN sudo: REFUSED user=bo_b target=- ip=203.0.113.7",
                "ERROR sudo: SESSION_INVALIDATED user=carol_"), entries.lines);
    }

    @Test
    public void writesAValueThatIsNotATextAsItsText() {
        SudoAudit.info("sudo: GRANTED seconds={} unit={}", 900, TimeUnit.SECONDS);

        assertEquals(List.of("INFO sudo: GRANTED seconds=900 unit=SECONDS"), entries.lines);
    }

    @Test
    public void writesAnEntryThatHasNoValue() {
        SudoAudit.warn("sudo: REVOKED_ALL every elevation granted by this node is ended");

        assertEquals(List.of("WARN sudo: REVOKED_ALL every elevation granted by this node is ended"), entries.lines);
    }

    @Test
    public void writesNothingAtALevelThatIsSwitchedOff() {
        Configurator.setLevel(AUDIT_LOGGER, Level.OFF);

        SudoAudit.info("sudo: GRANTED user={}", "alice");
        SudoAudit.warn("sudo: REFUSED user={}", "bob");
        SudoAudit.error("sudo: SESSION_INVALIDATED user={}", "carol");

        assertTrue(entries.lines.isEmpty());
    }

    private static Logger auditLogger() {
        return (Logger) LogManager.getLogger(AUDIT_LOGGER);
    }

    /** Keeps what the audit logger writes. */
    private static final class Entries extends AbstractAppender {

        private final List<String> lines = new ArrayList<>();
        private final List<String> loggerNames = new ArrayList<>();

        private Entries() {
            super("entries-of-the-test", null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(LogEvent event) {
            lines.add(event.getLevel() + " " + event.getMessage().getFormattedMessage());
            loggerNames.add(event.getLoggerName());
        }
    }
}
