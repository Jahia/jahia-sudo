package org.jahia.community.sudo.audit;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SudoAuditTest {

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
    public void usesOneLoggerWithAFixedName() {
        assertEquals("org.jahia.community.sudo.audit", SudoAudit.LOG.getName());
    }
}
