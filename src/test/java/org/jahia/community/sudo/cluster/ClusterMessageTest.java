package org.jahia.community.sudo.cluster;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ClusterMessageTest {

    private static final String REVISION = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String ID_A = "0123456789abcdef0123456789abcdef";
    private static final String ID_B = "fedcba9876543210fedcba9876543210";

    private static ClusterMessage decode(Object raw) throws MalformedMessageException {
        return ClusterMessage.decode(raw);
    }

    private static String reasonOf(Object raw) {
        return assertThrows(MalformedMessageException.class, () -> ClusterMessage.decode(raw)).getReason();
    }

    @Test
    public void anEpochSurvivesTheTripBetweenTwoNodes() throws Exception {
        ClusterMessage message = decode(ClusterMessage.epoch("node-a", 1_700_000_000_000L, EpochReason.REVOKE).encode());

        assertEquals(MessageKind.EPOCH, message.getKind());
        assertEquals("node-a", message.getNode());
        assertEquals(1_700_000_000_000L, message.getEpoch());
        assertEquals(EpochReason.REVOKE, message.getReason());
        assertNull(message.getUser());
    }

    @Test
    public void aFailureCarriesThePathOfTheUserOnly() throws Exception {
        ClusterMessage message = decode(ClusterMessage.failure("node-b", "/users/ab/cd/ef/alice").encode());

        assertEquals(MessageKind.FAILURE, message.getKind());
        assertEquals("/users/ab/cd/ef/alice", message.getUser());
        assertEquals(0L, message.getEpoch());
        assertNull(message.getReason());
        assertNull(message.getRevision());
    }

    @Test
    public void aSaveCarriesItsUserAndTheRevisionOfTheNewSettings() throws Exception {
        ClusterMessage message = decode(ClusterMessage.saved("node-b", "jean dupont; root=yes", REVISION).encode());

        assertEquals(MessageKind.SAVED, message.getKind());
        assertEquals("jean dupont; root=yes", message.getUser());
        assertEquals(REVISION, message.getRevision());
    }

    @Test
    public void aSyncCarriesTheNodeOnly() throws Exception {
        ClusterMessage message = decode(ClusterMessage.sync("node-a").encode());

        assertEquals(MessageKind.SYNC, message.getKind());
        assertEquals("node-a", message.getNode());
    }

    @Test
    public void anEndOfElevationsCarriesTheirIdentifiersExpiriesAndEpochs() throws Exception {
        List<EndedElevation> ended = List.of(new EndedElevation(ID_A, 1_700_000_900_000L, 1_700_000_000_000L),
                new EndedElevation(ID_B, 2L, 0L));

        ClusterMessage message = decode(ClusterMessage.ended("node-a", ended).encode());

        assertEquals(MessageKind.ENDED, message.getKind());
        assertEquals("node-a", message.getNode());
        assertEquals(ended, message.getEnded());
        assertNull(message.getUser());
        assertEquals(0L, message.getEpoch());
        assertTrue("another kind carries no end", decode(ClusterMessage.sync("node-a").encode()).getEnded().isEmpty());
    }

    @Test
    public void anEndOfElevationsHoldsABoundedNumberOfThemAndStaysUnderTheLimit() throws Exception {
        List<EndedElevation> most = new ArrayList<>();
        for (int i = 0; i < ClusterMessage.MAX_ENDED; i++) {
            most.add(new EndedElevation(String.format("%032x", i), Long.MAX_VALUE, Long.MAX_VALUE));
        }
        // ':' and '@' take three characters each once encoded: the longest node that a message can name.
        String text = ClusterMessage.ended(":".repeat(50) + "@".repeat(50), most).encode();

        assertTrue(text.length() + " characters", text.length() <= ClusterMessage.MAX_LENGTH);
        assertEquals(most, decode(text).getEnded());
        List<EndedElevation> tooMany = new ArrayList<>(most);
        tooMany.add(new EndedElevation("f".repeat(32), 2L, 1L));
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.ended("a", tooMany));
        List<EndedElevation> none = List.of();
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.ended("a", none));
    }

    @Test
    public void ignoresAnEndOfElevationsThatIsNotValid() {
        String item = ID_A + "%3A5%3A1";
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations="));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + item + "%2C"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + item + "%2C" + item));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + ID_A.toUpperCase() + "%3A5%3A1"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + ID_A.substring(2) + "%3A5%3A1"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + ID_A + "%3A0%3A1"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + ID_A + "%3A5%3A-1"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + ID_A + "%3A5"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + ID_A + "%3A5%3A1%3A1"));
        assertEquals("BAD_FIELD",
                reasonOf("sudo1;kind=ended;node=a;elevations=" + ID_A + "%3A99999999999999999999%3A1"));
    }

    @Test
    public void ignoresAnEndOfElevationsWithAFieldOfAnotherKindOrTooManyItems() {
        String item = ID_A + "%3A5%3A1";
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + item + ";user=root"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=epoch;node=a;epoch=5;reason=sync;elevations=" + item));
        StringBuilder many = new StringBuilder(String.format("%032x%%3A5%%3A1", 0));
        for (int i = 1; i <= ClusterMessage.MAX_ENDED; i++) {
            many.append(String.format("%%2C%032x%%3A5%%3A1", i));
        }
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=ended;node=a;elevations=" + many));
    }

    @Test
    public void anEndedElevationRefusesAValueThatAMessageCouldNotCarry() {
        assertThrows(IllegalArgumentException.class, () -> new EndedElevation(null, 2L, 1L));
        assertThrows(IllegalArgumentException.class, () -> new EndedElevation("short", 2L, 1L));
        assertThrows(IllegalArgumentException.class, () -> new EndedElevation(ID_A, 0L, 1L));
        assertThrows(IllegalArgumentException.class, () -> new EndedElevation(ID_A, 2L, -1L));
        assertEquals(new EndedElevation(ID_A, 2L, 1L), new EndedElevation(ID_A, 2L, 1L));
        assertEquals(new EndedElevation(ID_A, 2L, 1L).hashCode(), new EndedElevation(ID_A, 2L, 1L).hashCode());
        assertNotEquals(new EndedElevation(ID_A, 2L, 1L), new EndedElevation(ID_B, 2L, 1L));
        assertNotEquals(new EndedElevation(ID_A, 2L, 1L), new EndedElevation(ID_A, 3L, 1L));
        assertNotEquals(new EndedElevation(ID_A, 2L, 1L), new EndedElevation(ID_A, 2L, 2L));
        assertTrue(new EndedElevation(ID_A, 2L, 1L).toString().contains(ID_A));
    }

    @Test
    public void theTextIsShortAndPlain() {
        String text = ClusterMessage.epoch("node-a", 5L, EpochReason.SYNC).encode();

        assertEquals("sudo1;kind=epoch;node=node-a;epoch=5;reason=sync", text);
    }

    @Test
    public void ignoresWhatIsNotText() {
        assertEquals("NOT_TEXT", reasonOf(null));
        assertEquals("NOT_TEXT", reasonOf(42L));
        assertEquals("NOT_TEXT", reasonOf(new java.util.HashMap<String, String>()));
    }

    @Test
    public void ignoresATextOfAnotherModuleOrVersion() {
        assertEquals("NOT_A_SUDO_MESSAGE", reasonOf(""));
        assertEquals("NOT_A_SUDO_MESSAGE", reasonOf("sudo2;kind=sync;node=a"));
        assertEquals("NOT_A_SUDO_MESSAGE", reasonOf("hello"));
    }

    @Test
    public void ignoresATextThatIsTooLong() {
        StringBuilder text = new StringBuilder("sudo1;kind=sync;node=a");
        while (text.length() <= ClusterMessage.MAX_LENGTH) {
            text.append('x');
        }

        assertEquals("TOO_LONG", reasonOf(text.toString()));
    }

    @Test
    public void ignoresAnUnknownKind() {
        assertEquals("UNKNOWN_KIND", reasonOf("sudo1;kind=grant;node=a"));
        assertEquals("UNKNOWN_KIND", reasonOf("sudo1;node=a"));
    }

    @Test
    public void ignoresAFieldThatIsMissingUnknownOrRepeated() {
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=epoch;node=a;epoch=5"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=sync;node=a;target=root"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=sync"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=sync;node=a;novalue"));
        assertEquals("DUPLICATE_FIELD", reasonOf("sudo1;kind=sync;node=a;node=b"));
    }

    @Test
    public void ignoresAValueThatIsNotValid() {
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=epoch;node=a;epoch=0;reason=revoke"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=epoch;node=a;epoch=-5;reason=revoke"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=epoch;node=a;epoch=99999999999999999999;reason=revoke"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=epoch;node=a;epoch=5;reason=grant"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=sync;node=a%20b"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=failure;node=a;user=users/alice"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=saved;node=a;user=root;revision=ABC"));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=saved;node=a;user=%20;revision=" + REVISION));
    }

    @Test
    public void ignoresANameOrAPathThatHidesText() {
        // A line break could forge a line of the audit; a mark of direction could reorder it.
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=saved;node=a;user=root%0Asudo%3A+GRANTED;revision=" + REVISION));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=saved;node=a;user=ro%E2%80%AEot;revision=" + REVISION));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=failure;node=a;user=%2Fusers%2Fa%0Ab"));
    }

    @Test
    public void ignoresAValueThatIsTooLong() {
        String name = "n".repeat(MessageFields.MAX_NAME_LENGTH + 1);
        String path = "/" + "p".repeat(MessageFields.MAX_PATH_LENGTH);

        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=saved;node=a;user=" + name + ";revision=" + REVISION));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=failure;node=a;user=" + path));
    }

    @Test
    public void ignoresABrokenEncoding() {
        assertEquals("BAD_ENCODING", reasonOf("sudo1;kind=failure;node=a;user=%2"));
    }

    @Test
    public void refusesToBuildAMessageThatItCouldNotRead() {
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.sync(null));
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.sync("node a"));
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.epoch("a", 0L, EpochReason.REVOKE));
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.failure("a", "alice"));
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.saved("a", "root\n", REVISION));
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.saved("a", "root", "short"));
    }

    /** Long values, characters of control and format, separators of the message and of a URL, and characters out of the BMP. */
    private static List<String> hostileValues() {
        List<String> values = new ArrayList<>(List.of("a", "=", ";", "%", "%2", "+", " ", "a b", "a=b;c%d",
                "line\nbreak", "tab\there", "nul\u0000", "soft\u00ADhyphen", "zero\u200Bwidth", "\u202Eright",
                "\uD83D\uDE00", "lone\uD800", "\uDC00lone", "\u00E9t\u00E9", "\u4E2D\u6587"));
        for (String unit : List.of("x", "\u00E9", "\u4E2D", "\uD83D\uDE00", "%", ":")) {
            for (int count : new int[] {50, 100, 101, 200, 255, 256, 511, 512, 513, 2048}) {
                values.add(unit.repeat(count));
                values.add("/" + unit.repeat(count));
            }
        }
        return values;
    }

    /** A message that the module builds is one that every node reads back whole; one that it cannot read is not built. */
    private static void assertReadBackOrNotBuilt(java.util.function.Supplier<ClusterMessage> factory) throws Exception {
        ClusterMessage built;
        try {
            built = factory.get();
        } catch (IllegalArgumentException e) {
            return;
        }
        String text = built.encode();
        assertTrue("at most " + ClusterMessage.MAX_LENGTH + ": " + text.length(), text.length() <= ClusterMessage.MAX_LENGTH);
        ClusterMessage read = decode(text);
        assertEquals(built.getKind(), read.getKind());
        assertEquals(built.getNode(), read.getNode());
        assertEquals(built.getUser(), read.getUser());
        assertEquals(built.getRevision(), read.getRevision());
        assertEquals(built.getEpoch(), read.getEpoch());
        assertEquals(built.getEnded(), read.getEnded());
        assertEquals(text, read.encode());
    }

    @Test
    public void everyMessageThatTheModuleBuildsIsReadBackWholeByEveryNode() throws Exception {
        String longestNode = "@:".repeat(50);
        List<EndedElevation> longest = new ArrayList<>();
        for (int i = 0; i < ClusterMessage.MAX_ENDED; i++) {
            longest.add(new EndedElevation(String.format("%032x", i), Long.MAX_VALUE, Long.MAX_VALUE));
        }
        assertReadBackOrNotBuilt(() -> ClusterMessage.ended(longestNode, longest));
        assertEquals("the longest end of elevations is built", ClusterMessage.MAX_ENDED,
                ClusterMessage.ended(longestNode, longest).getEnded().size());
        assertReadBackOrNotBuilt(() -> ClusterMessage.epoch(longestNode, Long.MAX_VALUE, EpochReason.LIST_FULL));
        assertReadBackOrNotBuilt(() -> ClusterMessage.ack(longestNode, Long.MAX_VALUE));
        assertReadBackOrNotBuilt(() -> ClusterMessage.granted(longestNode, "f".repeat(64)));
        for (String value : hostileValues()) {
            for (String node : List.of("a", longestNode, value)) {
                assertReadBackOrNotBuilt(() -> ClusterMessage.failure(node, value));
                assertReadBackOrNotBuilt(() -> ClusterMessage.saved(node, value, REVISION));
                assertReadBackOrNotBuilt(() -> ClusterMessage.granted(node, value));
                assertReadBackOrNotBuilt(() -> ClusterMessage.sync(node));
            }
        }
    }

    @Test
    public void aMessageLongerThanTheLimitIsNeverBuilt() {
        // A path of 512 characters is valid, but its encoded form is far beyond the limit.
        String path = "/" + "\u4E2D".repeat(MessageFields.MAX_PATH_LENGTH - 1);

        String longestNode = "@:".repeat(50);
        String longName = "\u4E2D".repeat(200);

        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.failure("node-a", path));
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.saved(longestNode, longName, REVISION));
    }

    @Test
    public void aGrantCarriesTheDigestOfThePathOfTheUser() throws Exception {
        String digest = "0123456789abcdef".repeat(4);
        String upperCase = digest.toUpperCase(java.util.Locale.ROOT);

        assertEquals(digest, decode(ClusterMessage.granted("node-a", digest).encode()).getUser());
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.granted("node-a", "/users/ab/alice"));
        assertThrows(IllegalArgumentException.class, () -> ClusterMessage.granted("node-a", upperCase));
        assertEquals("BAD_FIELD", reasonOf("sudo1;kind=granted;node=a;user=%2Fusers%2Fab%2Falice"));
    }

    @Test
    public void theLabelsOfTheKindsAndReasonsAreReadBack() {
        for (MessageKind kind : MessageKind.values()) {
            assertEquals(kind, MessageKind.fromLabel(kind.label()).orElseThrow());
        }
        for (EpochReason reason : EpochReason.values()) {
            assertEquals(reason, EpochReason.fromLabel(reason.label()).orElseThrow());
        }
        assertTrue(MessageKind.fromLabel(null).isEmpty());
    }
}
