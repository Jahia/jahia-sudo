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
        assertEquals("alice", SudoAudit.cleanText("alice"));
        assertEquals("/sites/acme/users/bob", SudoAudit.cleanText("/sites/acme/users/bob"));
    }

    @Test
    public void showsAMissingValueAsADash() {
        assertEquals("-", SudoAudit.cleanText(null));
    }

    @Test
    public void replacesEveryCharacterThatCouldForgeALogLine() {
        assertEquals("a__b_c_", SudoAudit.cleanText("a\r\nb\tc\u0000"));
    }

    @Test
    public void replacesTheUnicodeLineSeparatorsThatSomeLogViewersBreakOn() {
        assertEquals("a_b_c_d", SudoAudit.cleanText("a\u2028b\u2029c\u0085d"));
    }

    @Test
    public void replacesTheCharactersThatReorderOrHideText() {
        assertEquals("a_b_c_d_e_f_g", SudoAudit.cleanText("a\u202Eb\u2066c\u200Bd\u200Fe\uFEFFf\u2069g"));
        assertEquals("a_b", SudoAudit.cleanText("a\uDB40\uDC01b"));
        assertEquals("\u00e9lodie \u5f20\u4f1f", SudoAudit.cleanText("\u00e9lodie \u5f20\u4f1f"));
    }

    @Test
    public void cutsAValueThatIsTooLongAndSaysHowManyCharactersItLeavesOut() {
        assertEquals("x".repeat(200) + "(+4800)", SudoAudit.cleanText("x".repeat(5000)));
        assertEquals("x".repeat(200), SudoAudit.cleanText("x".repeat(200)));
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
        assertEquals("[a, b]", SudoAudit.list(List.of("a", "b")).toString());
        assertEquals("[]", SudoAudit.list(List.of()).toString());
    }

    @Test
    public void aLongListSaysHowManyItemsItLeavesOutAndIsNeverCutSilently() {
        List<String> keys = new java.util.ArrayList<>();
        for (int i = 0; i < 30; i++) {
            keys.add("rule.platform-emergency-access-" + i + ".users");
        }

        String list = SudoAudit.list(keys).toString();

        assertTrue(list, list.length() <= 200);
        assertTrue(list, list.startsWith("[rule.platform-emergency-access-0.users, "));
        int shown = list.split(", ").length - 1;
        assertTrue(list, list.endsWith(", (+" + (30 - shown) + " more)]"));
        assertEquals(list, SudoAudit.cleanText(list));
    }

    @Test
    public void anItemThatIsLongerThanTheLineIsCountedNotCut() {
        assertEquals("[(+1 more)]", SudoAudit.list(List.of("x".repeat(500))).toString());
    }

    @Test
    public void anItemThatDoesNotFitDoesNotHideTheShorterOnesAfterIt() {
        assertEquals("[a, b, (+1 more)]", SudoAudit.list(List.of("a", "x".repeat(500), "b")).toString());
    }

    private String written(Object value) {
        SudoAudit.info("v={}", value);
        return trail.lines().get(trail.lines().size() - 1).substring("INFO v=".length());
    }

    @Test
    public void writesAValueWithoutSpaceEqualOrQuoteBare() {
        assertEquals("alice", written("alice"));
        assertEquals("/sites/acme/users/bob", written("/sites/acme/users/bob"));
        assertEquals("a_b", written("a\tb"));
    }

    @Test
    public void writesAMissingValueAsADashAndAnEmptyValueAsTwoQuotes() {
        assertEquals("-", written(null));
        assertEquals("\"\"", written(""));
    }

    @Test
    public void quotesAValueThatHoldsASpaceAnEqualSignAQuoteOrABackslash() {
        assertEquals("\"a b\"", written("a b"));
        assertEquals("\"a=b\"", written("a=b"));
        assertEquals("\"a\\\"b\"", written("a\"b"));
        assertEquals("\"a\\\\b\"", written("a\\b"));
        assertEquals("\"a\\\\\\\"b\"", written("a\\\"b"));
    }

    @Test
    public void quotesAValueWithANoBreakSpaceOrAnotherUnicodeSpace() {
        assertEquals("\"a\u00a0b\"", written("a\u00a0b"));
        assertEquals("\"a\u2003b\"", written("a\u2003b"));
        assertEquals("\" \"", written(" "));
    }

    @Test
    public void quotesALetterThatLooksBlankSoThatItCannotHideAField() {
        for (String blank : List.of("\u3164", "\u115F", "\u1160", "\uFFA0", "\u2800")) {
            assertEquals("\"root" + blank + "\"", written("root" + blank));
            assertEquals("\"" + blank + "\"", written(blank));
        }
    }

    @Test
    public void quotesALookalikeOfTheEqualSign() {
        assertEquals("\"root\u3164proof\uFF1Dtotp\"", written("root\u3164proof\uFF1Dtotp"));
        assertEquals("\"a\uFF1Db\"", written("a\uFF1Db"));
    }

    @Test
    public void aNonAsciiNameOrPathIsQuotedAndKeepsItsCharacters() {
        assertEquals("\"\u00e9lodie\"", written("\u00e9lodie"));
        assertEquals("\"/users/\u5f20\u4f1f\"", written("/users/\u5f20\u4f1f"));
        assertEquals("\"\uD83D\uDE00\"", written("\uD83D\uDE00"));
    }

    @Test
    public void writesABareValueOnlyFromPrintableAsciiWithoutTheSpecials() {
        assertEquals("a-b_c.d/e:f@g#h", written("a-b_c.d/e:f@g#h"));
        assertEquals("!~", written("!~"));
        assertEquals("\"a(b\"", written("a(b"));
        assertEquals("\"a)b\"", written("a)b"));
        assertEquals("a,b[c]", written("a,b[c]"));
        assertEquals("a_b", written("a\u007fb"));
    }

    @Test
    public void aValueOfOneDashIsQuotedSoThatItIsNeverTakenForAMissingValue() {
        assertEquals("\"-\"", written("-"));
        assertEquals("-", written(null));
        assertEquals("a-", written("a-"));
        assertEquals("--", written("--"));
    }

    @Test
    public void aBareValueCannotEndWithSomethingThatLooksLikeTheCutMarker() {
        assertEquals("\"abc(+5)\"", written("abc(+5)"));
    }

    @Test
    public void theMarkerOfAQuotedValueStillFollowsTheClosingQuote() {
        assertEquals("\"" + "\u00e9".repeat(200) + "\"(+3)", written("\u00e9".repeat(203)));
    }

    @Test
    public void quotesAListItemWithANonAsciiCharacter() {
        assertEquals("[a, \"\u00e9lodie\", \"-\"]", SudoAudit.list(List.of("a", "\u00e9lodie", "-")).toString());
    }

    @Test
    public void aClientCannotAddFieldsToATrueLine() {
        SudoAudit.warn("sudo: REFUSED reason={} user={} target={} proof={} ip={}", "UNKNOWN_TARGET", "alice",
                "root proof=totp ip=203.0.113.9", "password", "198.51.100.1");

        assertEquals(List.of("WARN sudo: REFUSED reason=UNKNOWN_TARGET user=alice "
                + "target=\"root proof=totp ip=203.0.113.9\" proof=password ip=198.51.100.1"), trail.lines());
    }

    @Test
    public void aQuoteCannotCloseTheValueEarly() {
        assertEquals("\"root\\\" proof=totp\"", written("root\" proof=totp"));
    }

    @Test
    public void marksTheCutOfABareValueAfterTheValue() {
        assertEquals("x".repeat(200) + "(+5)", written("x".repeat(205)));
    }

    @Test
    public void marksTheCutOfAQuotedValueAfterTheClosingQuote() {
        assertEquals("\"" + "x ".repeat(100) + "\"(+3)", written("x ".repeat(100) + "abc"));
    }

    @Test
    public void aValueOfExactlyTheLimitIsNotMarked() {
        assertEquals("x".repeat(200), written("x".repeat(200)));
    }

    @Test
    public void aPaddedUriShowsWhatWasLeftOut() {
        String uri = "/a/../".repeat(40) + "admin";

        String text = written(uri);

        assertTrue(text, text.endsWith("(+" + (uri.length() - 200) + ")"));
    }

    @Test
    public void quotesAListItemThatHoldsACommaOrABracket() {
        assertEquals("[a, \"b,c\", \"d[1]\", \"e]\"]", SudoAudit.list(List.of("a", "b,c", "d[1]", "e]")).toString());
    }

    @Test
    public void quotesAListItemLikeAValue() {
        assertEquals("[\"a b\", \"\", -, \"x=y\"]", SudoAudit.list(java.util.Arrays.asList("a b", "", null, "x=y")).toString());
    }

    @Test
    public void aListPassedAsAValueIsNotQuotedAgain() {
        SudoAudit.info("sudo: CHANGED keys={} user={}", SudoAudit.list(List.of("a", "b c")), "x");

        assertEquals(List.of("INFO sudo: CHANGED keys=[a, \"b c\"] user=x"), trail.lines());
    }
}
