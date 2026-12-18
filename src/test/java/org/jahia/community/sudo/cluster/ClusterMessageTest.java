package org.jahia.community.sudo.cluster;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ClusterMessageTest {

    private static final String REVISION = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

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
