package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.community.sudo.config.KarafDataFile;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class RevocationTest {

    private static final String SETTINGS = "a".repeat(64);
    private static final String OTHER_SETTINGS = "b".repeat(64);

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private long now;
    private Path file;
    private RevocationStore store;
    private Revocation revocation;
    private AuditTrail audit;

    @Before
    public void setUp() {
        now = 5_000L;
        file = folder.getRoot().toPath().resolve("jahia-sudo").resolve(RevocationStore.FILE_NAME);
        store = new RevocationStore(new KarafDataFile(file));
        revocation = new Revocation(() -> now, store);
        audit = AuditTrail.open();
    }

    @After
    public void tearDown() {
        audit.close();
    }

    @Test
    public void aFirstStartEndsEveryElevationGrantedBefore() {
        // A new node, or a data folder that was emptied, cannot know what was revoked before.
        assertEquals(Optional.empty(), revocation.load());
        assertEquals(now, revocation.current());
        assertTrue("a first start is no failure", audit.lines().isEmpty());
    }

    @Test
    public void anAdvanceIsKeptAndReadAgainAtTheNextStart() throws IOException {
        long epoch = revocation.advance(SETTINGS);

        Revocation restarted = new Revocation(() -> now, store);

        assertEquals(Optional.of(SETTINGS), restarted.load());
        assertEquals(epoch, restarted.current());
        assertEquals(epoch, store.read().orElseThrow().getEpoch());
    }

    @Test
    public void eachAdvanceMovesForwardEvenWhenTheClockDoesNot() {
        long first = revocation.advance(SETTINGS);
        long second = revocation.advance(SETTINGS);

        assertEquals(now, first);
        assertEquals(now + 1, second);
    }

    @Test
    public void aHigherEpochOfAnotherNodeIsTakenAndKept() throws IOException {
        revocation.remember(SETTINGS);

        revocation.load();
        assertEquals(Revocation.Merge.MOVED, revocation.merge(9_000L));
        assertEquals(Revocation.Merge.KNOWN, revocation.merge(9_000L));
        assertEquals(Revocation.Merge.KNOWN, revocation.merge(10L));
        assertEquals(9_000L, revocation.current());
        assertEquals(9_000L, store.read().orElseThrow().getEpoch());
    }

    @Test
    public void anEpochTooFarInTheFutureIsRefused() {
        assertEquals(Revocation.Merge.REFUSED, revocation.merge(now + Revocation.MAX_FUTURE_MILLIS + 1L));
        assertEquals(0L, revocation.current());
        assertEquals(Revocation.Merge.MOVED, revocation.merge(now + Revocation.MAX_FUTURE_MILLIS));
    }

    @Test
    public void aNewRevisionOfTheSettingsIsKeptWithoutARevocation() throws IOException {
        revocation.remember(SETTINGS);
        revocation.remember(OTHER_SETTINGS);

        assertEquals(OTHER_SETTINGS, store.read().orElseThrow().getSettings());
        assertEquals(0L, revocation.current());
    }

    @Test
    public void aStateThatCannotBeReadEndsEveryElevationGrantedBefore() throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, "epoch=12\nsettings=short\n".getBytes(StandardCharsets.UTF_8));

        assertEquals(Optional.empty(), revocation.load());

        assertEquals(now, revocation.current());
        assertEquals(List.of("WARN sudo: REVOCATION_STATE_FAILED operation=read reason=IOException"), audit.lines());
    }

    @Test
    public void withoutADataFolderAStartEndsEveryElevationGrantedBefore() {
        Revocation volatileState = new Revocation(() -> now, new RevocationStore(new KarafDataFile(null)));

        assertEquals(Optional.empty(), volatileState.load());
        assertEquals(now, volatileState.current());
        assertTrue("nothing to fail on", audit.lines().isEmpty());
    }

    @Test
    public void aStateThatCannotBeWrittenIsAuditedAndTheEpochStillMoves() throws IOException {
        Files.createDirectories(file);

        long epoch = revocation.advance(SETTINGS);

        assertEquals(epoch, revocation.current());
        assertEquals(1, audit.lines().size());
        assertTrue(audit.lines().get(0), audit.lines().get(0).startsWith(
                "WARN sudo: REVOCATION_STATE_FAILED operation=write reason="));
    }

    @Test
    public void aStateThatCannotBeWrittenIsNotKeptAndTheNextStartEndsEveryElevation() throws IOException {
        store.write(100L, SETTINGS);
        RevocationStore failing = new RevocationStore(new KarafDataFile(file)) {
            @Override
            void write(long epoch, String settings) throws IOException {
                throw new IOException("disk full");
            }
        };
        revocation.setStore(failing);

        revocation.advance(SETTINGS);

        assertFalse("the command must say that the state is not kept", revocation.isKept());
        assertEquals("the old state is removed: it would bring back what this revocation ended", Optional.empty(),
                store.read());
        assertEquals(List.of("WARN sudo: REVOCATION_STATE_FAILED operation=write reason=IOException"
                + " next-start=ends-every-elevation"), audit.lines());
        now += 60_000L;
        Revocation restarted = new Revocation(() -> now, store);
        restarted.load();
        assertEquals("the next start ends every elevation granted before it", now, restarted.current());
    }

    @Test
    public void aStateThatIsWrittenAgainIsKeptAgain() {
        RevocationStore failing = new RevocationStore(new KarafDataFile(file)) {
            @Override
            void write(long epoch, String settings) throws IOException {
                throw new IOException("disk full");
            }
        };
        revocation.setStore(failing);
        revocation.advance(SETTINGS);
        revocation.setStore(store);

        revocation.advance(SETTINGS);

        assertTrue(revocation.isKept());
    }

    @Test
    public void aKeptEpochFurtherInTheFutureThanTheBoundCannotBeRead() throws IOException {
        store.write(now + Revocation.MAX_FUTURE_MILLIS + 1L, SETTINGS);

        assertEquals(Optional.empty(), revocation.load());

        assertEquals("every elevation ends, and the epoch starts again at now", now, revocation.current());
        assertEquals(List.of("WARN sudo: REVOCATION_STATE_FAILED operation=read reason=EPOCH_IN_THE_FUTURE"),
                audit.lines());
    }

    @Test
    public void theLargestEpochCannotBeReadAndCannotHoldTheEpochForever() throws IOException {
        store.write(Long.MAX_VALUE, SETTINGS);

        revocation.load();
        assertEquals(now, revocation.current());

        assertEquals("the next revocation moves on from now", now + 1L, revocation.advance(SETTINGS));
    }

    @Test
    public void theBoundOfTheFutureSaturatesInsteadOfOverflowing() {
        now = Long.MAX_VALUE - 10L;

        assertEquals(Revocation.Merge.MOVED, revocation.merge(Long.MAX_VALUE - 5L));
        assertEquals("an epoch never moves back", Long.MAX_VALUE - 5L, revocation.advance(SETTINGS) - 1L);
    }

    @Test
    public void aNodeSendsABoundedNumberOfAnswersInASecondWhoeverAsks() {
        for (int i = 0; i < Revocation.MAX_SYNC_REPLIES_PER_SECOND; i++) {
            assertTrue(revocation.claimSyncReply("node-" + i));
        }

        assertFalse(revocation.claimSyncReply("node-x"));
        now += 1_000L;
        assertTrue(revocation.claimSyncReply("node-x"));
    }

    @Test
    public void aNodeAnswersANodeThatStartsAtMostOnceInItsInterval() {
        assertTrue(revocation.claimSyncReply("node-a"));
        assertFalse(revocation.claimSyncReply("node-a"));
        assertTrue("each node has its own interval", revocation.claimSyncReply("node-b"));

        now += Revocation.SYNC_REPLY_INTERVAL_MILLIS;

        assertTrue(revocation.claimSyncReply("node-a"));
    }

    @Test
    public void theStoreRefusesAFileWithAValueThatIsNotValid() throws IOException {
        KarafDataFile data = new KarafDataFile(file);
        data.write(Map.of("epoch", "99999999999999999999", "settings", SETTINGS), "test");
        assertThrows(IOException.class, store::read);

        data.write(Map.of("epoch", "-1", "settings", SETTINGS), "test");
        assertThrows(IOException.class, store::read);

        data.write(Map.of("settings", SETTINGS), "test");
        assertThrows(IOException.class, store::read);
    }

    @Test
    public void theStoreReadsWhatItWrote() throws IOException {
        store.write(42L, SETTINGS);

        RevocationStore.Kept kept = store.read().orElseThrow();

        assertEquals(42L, kept.getEpoch());
        assertEquals(SETTINGS, kept.getSettings());
        assertTrue(store.isEnabled());
    }

    @Test
    public void aNodeThatAsksOftenCannotKeepTheOthersWithoutAnAnswer() {
        // The questions come at the pace that the bound of the whole node allows, within one interval of a node.
        long step = 1_000L / Revocation.MAX_SYNC_REPLIES_PER_SECOND;
        for (int i = 0; i < Revocation.MAX_NODES + 5; i++) {
            assertTrue(revocation.claimSyncReply("node-" + i));
            now += step;
        }
        assertTrue((Revocation.MAX_NODES + 5) * step < Revocation.SYNC_REPLY_INTERVAL_MILLIS);

        assertTrue("the oldest entry left", revocation.claimSyncReply("node-0"));
        assertFalse(revocation.claimSyncReply("node-" + (Revocation.MAX_NODES + 4)));
    }
}
