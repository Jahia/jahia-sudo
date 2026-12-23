package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.audit.AuditTrail;
import org.jahia.community.sudo.cluster.EndedElevation;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
            void write(Kept state) throws IOException {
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
            void write(Kept state) throws IOException {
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

    // ---------------------------------------------------------------- elevations ended one by one

    private static String id(int number) {
        return String.format("%032x", number);
    }

    private EndedElevation ended(int number, long expiresAt) {
        return new EndedElevation(id(number), expiresAt, now);
    }

    @Test
    public void anEndedElevationIsRememberedUntilItsExpiryAndAMargin() {
        long expiresAt = now + 900_000L;

        assertEquals(Revocation.Remember.ADDED, revocation.rememberEnded(ended(1, expiresAt), true));
        assertEquals(Revocation.Remember.KNOWN, revocation.rememberEnded(ended(1, expiresAt), true));

        assertTrue(revocation.isEnded(id(1)));
        assertFalse(revocation.isEnded(id(2)));
        now = expiresAt + Revocation.ENDED_MARGIN_MILLIS - 1L;
        assertTrue("a clock that moves back a little must not bring it back", revocation.isEnded(id(1)));
        now = expiresAt + Revocation.ENDED_MARGIN_MILLIS;
        assertFalse("it expired anyway: no need to remember it", revocation.isEnded(id(1)));
    }

    @Test
    public void anEndThatNoLongerMattersIsNotRemembered() {
        now = 10 * Revocation.ENDED_MARGIN_MILLIS;
        EndedElevation old = ended(1, now - Revocation.ENDED_MARGIN_MILLIS);

        assertEquals(Revocation.Remember.KNOWN, revocation.rememberEnded(old, true));

        assertFalse(revocation.isEnded(id(1)));
    }

    @Test
    public void anEndOfAnElevationThatClaimsAFarExpiryIsRememberedForTheLongestElevationOnly() {
        revocation.rememberEnded(ended(1, now + 10L * Revocation.MAX_ENDED_LIFE_MILLIS), false);

        now += Revocation.MAX_ENDED_LIFE_MILLIS - 1L;
        assertTrue(revocation.isEnded(id(1)));
        now += 1L;
        assertFalse(revocation.isEnded(id(1)));
    }

    @Test
    public void anEndWithAnEpochTooFarInTheFutureIsRefused() {
        EndedElevation future = new EndedElevation(id(1), now + 1_000L, now + Revocation.MAX_FUTURE_MILLIS + 1L);

        assertEquals(Revocation.Remember.REFUSED, revocation.rememberEnded(future, false));

        assertFalse(revocation.isEnded(id(1)));
    }

    @Test
    public void theEndedElevationsAreKeptWithTheEpochAndReadAgainAtTheNextStart() throws IOException {
        revocation.load();
        revocation.remember(SETTINGS);
        revocation.rememberEnded(ended(1, now + 900_000L), true);

        Revocation restarted = new Revocation(() -> now, store);

        assertEquals(Optional.of(SETTINGS), restarted.load());
        assertTrue(restarted.isEnded(id(1)));
        assertEquals(List.of(ended(1, now + 900_000L)), store.read().orElseThrow().getEnded());
    }

    @Test
    public void aRestartForgetsTheEndsThatExpiredWhileTheNodeWasStopped() {
        revocation.load();
        revocation.rememberEnded(ended(1, now + 1_000L), true);
        now += 1_000L + Revocation.ENDED_MARGIN_MILLIS;

        Revocation restarted = new Revocation(() -> now, store);
        restarted.load();

        assertFalse(restarted.isEnded(id(1)));
        assertTrue(restarted.recentlyEnded(Revocation.MAX_ENDED).isEmpty());
    }

    @Test
    public void anEndIsWrittenByTheWriterOfTheStateAtABoundedRateNeverByTheRequestThatEndsIt() throws IOException {
        ManualWrites writes = new ManualWrites();
        revocation = new Revocation(() -> now, store, writes);
        revocation.load();
        revocation.remember(SETTINGS);
        now += Revocation.MERGE_WRITE_INTERVAL_MILLIS;

        revocation.rememberEnded(ended(1, now + 900_000L), true);
        assertEquals("the request that ends it does not write", 0, store.read().orElseThrow().getEnded().size());
        revocation.rememberEnded(ended(2, now + 900_000L), true);
        revocation.rememberEnded(ended(3, now + 900_000L), false);
        assertEquals("one write takes them all", List.of(0L), writes.delays);
        writes.runAll();
        assertEquals(3, store.read().orElseThrow().getEnded().size());

        revocation.rememberEnded(ended(4, now + 900_000L), true);
        assertEquals("the next write waits for its second", List.of(0L, Revocation.MERGE_WRITE_INTERVAL_MILLIS),
                writes.delays);
        writes.runAll();
        assertEquals(4, store.read().orElseThrow().getEnded().size());
    }

    @Test
    public void anEndOfAnotherNodeIsWrittenAtABoundedRate() throws IOException {
        revocation.load();
        revocation.remember(SETTINGS);
        now += Revocation.MERGE_WRITE_INTERVAL_MILLIS;
        revocation.rememberEnded(ended(1, now + 900_000L), false);
        revocation.rememberEnded(ended(2, now + 900_000L), false);
        assertEquals("the second waits for its second", 1, store.read().orElseThrow().getEnded().size());

        now += Revocation.MERGE_WRITE_INTERVAL_MILLIS;
        revocation.flush();
        assertEquals(2, store.read().orElseThrow().getEnded().size());
    }

    @Test
    public void aWriteOfTheStateNeverHoldsTheRequestsThatReadIt() throws Exception {
        revocation.load();
        revocation.rememberEnded(ended(1, now + 900_000L), true);
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        revocation.setStore(new RevocationStore(new KarafDataFile(file)) {
            @Override
            void write(Kept state) throws IOException {
                writing.countDown();
                awaitQuietly(release);
                super.write(state);
            }
        });
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<Long> advance = threads.submit(() -> revocation.advance(SETTINGS));
            assertTrue(writing.await(5, TimeUnit.SECONDS));

            // A request asks the state while the file is written: it gets its answer at once.
            Future<Boolean> asked = threads.submit(() -> revocation.isEnded(id(1)));
            assertFalse("the advance covers the end", asked.get(2, TimeUnit.SECONDS));

            release.countDown();
            assertTrue(advance.get(5, TimeUnit.SECONDS) > 0);
            assertTrue(revocation.isKept());
        } finally {
            release.countDown();
            threads.shutdownNow();
        }
    }

    @Test
    public void whatWaitsForItsWriteIsWrittenWhenTheModuleStops() throws IOException {
        ManualWrites writes = new ManualWrites();
        revocation = new Revocation(() -> now, store, writes);
        revocation.load();
        revocation.remember(SETTINGS);
        revocation.rememberEnded(ended(1, now + 900_000L), true);

        revocation.writeWhatWaits();

        assertEquals(1, store.read().orElseThrow().getEnded().size());
    }

    // ---------------------------------------------------------------- the grants of each user

    private static final String ALICE = "/users/ab/alice";
    private static final String BOB = "/users/cd/bob";
    private static final long WINDOW = 1_020_000L;

    @Test
    public void theGrantsOfAUserAreBoundedInTheirWindow() {
        revocation.load();
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            assertTrue(revocation.reserveGrant(ALICE, WINDOW).isPresent());
            now += 1_000L;
        }

        assertTrue(revocation.reserveGrant(ALICE, WINDOW).isEmpty());
        assertTrue("another user has a budget of its own", revocation.reserveGrant(BOB, WINDOW).isPresent());
        now += WINDOW - Revocation.MAX_GRANTS * 1_000L + 1L;
        assertTrue("the first grant left the window", revocation.reserveGrant(ALICE, WINDOW).isPresent());
        assertTrue(revocation.reserveGrant(ALICE, WINDOW).isEmpty());
    }

    @Test
    public void aGrantThatDidNotHappenGivesItsPlaceBack() {
        revocation.load();
        long reserved = 0L;
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            reserved = revocation.reserveGrant(ALICE, WINDOW).orElseThrow();
        }

        revocation.cancelGrant(ALICE, reserved);

        assertTrue(revocation.reserveGrant(ALICE, WINDOW).isPresent());
    }

    @Test
    public void theGrantsOfAnotherNodeCountAndStayBounded() {
        revocation.load();
        for (int i = 0; i < Revocation.MAX_GRANTS * 3; i++) {
            revocation.recordGrant(GrantLedger.digest(ALICE));
        }

        assertTrue(revocation.reserveGrant(ALICE, WINDOW).isEmpty());
        assertEquals(Map.of(GrantLedger.digest(ALICE), Revocation.MAX_GRANTS), revocation.grantCounts(WINDOW));
    }

    /** Paths that no message can carry, and characters that the file escapes. */
    private static final List<String> HOSTILE_PATHS = List.of("/users/ab/ops\u00ADadmin", "/users/" + "x".repeat(5_000),
            "/users/" + "\u4E2D".repeat(600), "/users/a\u0000b\nc\rd", "/users/a=b;c%d:e#f!g\\h", "/users/\uD83D\uDE00",
            "/users/\uD800lone", "/users/\u202Eevil", "users/no-slash", " /users/space ", "");

    @Test
    public void theGrantsOfEveryUserAreKeptAcrossARestartWhateverItsPath() {
        revocation.load();
        revocation.remember(SETTINGS);
        long epoch = revocation.current();
        for (String path : HOSTILE_PATHS) {
            for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
                assertTrue(revocation.reserveGrant(path, WINDOW).isPresent());
            }
        }
        now += Revocation.MERGE_WRITE_INTERVAL_MILLIS;
        revocation.flush();
        now += 1_000L;

        Revocation restarted = new Revocation(() -> now, store);

        assertEquals("the file is read", Optional.of(SETTINGS), restarted.load());
        assertEquals("a restart does not end every elevation", epoch, restarted.current());
        for (String path : HOSTILE_PATHS) {
            assertTrue("the budget is kept for '" + path + "'", restarted.reserveGrant(path, WINDOW).isEmpty());
        }
        assertTrue(audit.lines().toString(), audit.lines().isEmpty());
    }

    @Test
    public void theStoreReadsBackEveryLineThatItWrites() throws IOException {
        Map<String, GrantLedger.Kept> grants = new java.util.TreeMap<>();
        for (String path : HOSTILE_PATHS) {
            grants.put(GrantLedger.digest(path), new GrantLedger.Kept(List.of(0L, Long.MAX_VALUE), GrantLedger.label(path)));
        }
        grants.put(GrantLedger.digest("/users/remote"), new GrantLedger.Kept(List.of(5L), null));
        List<EndedElevation> ends = List.of(new EndedElevation(id(1), Long.MAX_VALUE, Long.MAX_VALUE),
                new EndedElevation(id(2), 1L, 0L));
        store.write(new RevocationStore.Kept(Long.MAX_VALUE, SETTINGS, ends, grants));

        RevocationStore.Kept read = store.read().orElseThrow();

        assertEquals(Long.MAX_VALUE, read.getEpoch());
        assertEquals(SETTINGS, read.getSettings());
        assertEquals(ends, read.getEnded());
        assertEquals(grants.keySet(), read.getGrants().keySet());
        grants.forEach((user, held) -> {
            assertEquals(held.getTimes(), read.getGrants().get(user).getTimes());
            assertEquals(held.getLabel(), read.getGrants().get(user).getLabel());
        });
    }

    @Test
    public void theFileNamesEachUserByAFixedSizeDigestOfItsPath() throws IOException {
        revocation.load();
        revocation.remember(SETTINGS);
        revocation.reserveGrant(ALICE, WINDOW);

        Map<String, GrantLedger.Kept> grants = store.read().orElseThrow().getGrants();

        assertEquals(List.of(GrantLedger.digest(ALICE)), List.copyOf(grants.keySet()));
        assertTrue(GrantLedger.digest(ALICE).matches("[0-9a-f]{64}"));
        assertEquals(64, GrantLedger.digest("/users/" + "x".repeat(5_000)).length());
    }

    @Test
    public void aFullListNamesTheUsersByTheirPathAfterARestart() {
        revocation.load();
        revocation.remember(SETTINGS);
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            revocation.reserveGrant(ALICE, WINDOW);
        }
        revocation.reserveGrant("/users/ab/ops\u00ADadmin\n", WINDOW);
        now += Revocation.MERGE_WRITE_INTERVAL_MILLIS;
        revocation.flush();
        Revocation restarted = new Revocation(() -> now, store);
        restarted.load();

        for (int i = 0; i <= Revocation.MAX_ENDED; i++) {
            restarted.rememberEnded(new EndedElevation(id(i), now + 900_000L, restarted.current()), false);
        }

        assertEquals(List.of("WARN sudo: ENDED_LIST_FULL size=" + Revocation.MAX_ENDED
                + " every elevation is ended instead of forgetting an ended one largest-grants=[" + ALICE + ":"
                + Revocation.MAX_GRANTS + ", /users/ab/ops_admin_:1]"), audit.lines());
    }

    @Test
    public void aFullListNamesAUserThatOnlyOtherNodesGrantedByTheStartOfItsDigest() {
        revocation.load();
        revocation.recordGrant(GrantLedger.digest(BOB));
        for (int i = 0; i <= Revocation.MAX_ENDED; i++) {
            revocation.rememberEnded(new EndedElevation(id(i), now + 900_000L, revocation.current()), false);
        }

        assertEquals(List.of("WARN sudo: ENDED_LIST_FULL size=" + Revocation.MAX_ENDED
                + " every elevation is ended instead of forgetting an ended one largest-grants=[sha256:"
                + GrantLedger.digest(BOB).substring(0, 16) + ":1]"), audit.lines());
    }

    @Test
    public void aRevocationClearsTheBudgetsAndAChangeOfTheSettingsKeepsThem() {
        revocation.load();
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            revocation.reserveGrant(ALICE, WINDOW);
        }

        revocation.advance(OTHER_SETTINGS);
        assertTrue("a change of the settings keeps the budgets", revocation.reserveGrant(ALICE, WINDOW).isEmpty());

        revocation.revoke(SETTINGS);
        assertTrue("a revocation clears the budgets", revocation.reserveGrant(ALICE, WINDOW).isPresent());
    }

    @Test
    public void aRevocationOfAnotherNodeClearsTheBudgetsAndAnotherEpochKeepsThem() {
        revocation.load();
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            revocation.reserveGrant(ALICE, WINDOW);
        }

        assertEquals(Revocation.Merge.REFUSED, revocation.merge(now + Revocation.MAX_FUTURE_MILLIS + 1L, true));
        assertTrue("an epoch that the node refuses clears nothing", revocation.reserveGrant(ALICE, WINDOW).isEmpty());
        assertEquals(Revocation.Merge.MOVED, revocation.merge(now + 1L, false));
        assertTrue("another epoch keeps the budgets", revocation.reserveGrant(ALICE, WINDOW).isEmpty());

        revocation.merge(now + 2L, true);

        assertTrue("a revocation clears the budgets", revocation.reserveGrant(ALICE, WINDOW).isPresent());
        assertEquals(1, revocation.grantCounts(WINDOW).size());
    }

    @Test
    public void aFullLedgerLetsTheUserWhoseLastGrantIsTheOldestLeave() {
        revocation.load();
        for (int i = 0; i < Revocation.MAX_GRANT_USERS; i++) {
            revocation.recordGrant(GrantLedger.digest("/users/" + i));
            now += 1L;
        }
        revocation.reserveGrant("/users/0", WINDOW);

        revocation.recordGrant(GrantLedger.digest("/users/new"));

        Map<String, Integer> counts = revocation.grantCounts(WINDOW);
        assertEquals(Revocation.MAX_GRANT_USERS, counts.size());
        assertEquals("its last grant is recent", Integer.valueOf(2), counts.get(GrantLedger.digest("/users/0")));
        assertFalse("its last grant is the oldest", counts.containsKey(GrantLedger.digest("/users/1")));
    }

    @Test
    public void theGrantsAreKeptWithTheEpochAndReadAgainAtTheNextStart() throws IOException {
        revocation.load();
        revocation.remember(SETTINGS);
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            revocation.reserveGrant(ALICE, WINDOW);
        }
        now += Revocation.MERGE_WRITE_INTERVAL_MILLIS;
        revocation.flush();

        Revocation restarted = new Revocation(() -> now, store);
        restarted.load();

        assertTrue("a restart does not give the budget back", restarted.reserveGrant(ALICE, WINDOW).isEmpty());
        assertEquals(Revocation.MAX_GRANTS, store.read().orElseThrow().getGrants().get(GrantLedger.digest(ALICE)).getTimes().size());
    }

    @Test
    public void theStoreRefusesGrantsThatAreNotValid() throws IOException {
        KarafDataFile data = new KarafDataFile(file);
        String user = "granted." + GrantLedger.digest("/users/a");
        data.write(Map.of("epoch", "5", "settings", SETTINGS, user, "x"), "test");
        assertThrows(IOException.class, store::read);

        data.write(Map.of("epoch", "5", "settings", SETTINGS, "granted./users/a", "5"), "test");
        assertThrows("a path instead of its digest", IOException.class, store::read);

        String tooMany = String.join(",", java.util.Collections.nCopies(Revocation.MAX_GRANTS + 1, "5"));
        data.write(Map.of("epoch", "5", "settings", SETTINGS, user, tooMany), "test");
        assertThrows(IOException.class, store::read);

        data.write(Map.of("epoch", "5", "settings", SETTINGS, user, "5/a=b;c/d \\ e"), "test");
        assertEquals("a label of the user", 1, store.read().orElseThrow().getGrants().size());
        data.write(Map.of("epoch", "5", "settings", SETTINGS, user, "5/a\u202Eb"), "test");
        assertThrows("a label with a character that hides text", IOException.class, store::read);
        data.write(Map.of("epoch", "5", "settings", SETTINGS, user, "5/" + "a".repeat(GrantLedger.MAX_LABEL_LENGTH + 1)),
                "test");
        assertThrows("a label that is too long", IOException.class, store::read);
    }

    @Test
    public void aFullListNamesTheUsersWithTheMostGrants() {
        revocation.load();
        for (int i = 0; i < Revocation.MAX_GRANTS; i++) {
            revocation.reserveGrant(ALICE, WINDOW);
        }
        for (int i = 0; i < 3; i++) {
            revocation.reserveGrant(BOB, WINDOW);
        }
        for (int i = 0; i <= Revocation.MAX_ENDED; i++) {
            revocation.rememberEnded(new EndedElevation(id(i), now + 900_000L, revocation.current()), false);
        }

        assertEquals(List.of("WARN sudo: ENDED_LIST_FULL size=" + Revocation.MAX_ENDED
                + " every elevation is ended instead of forgetting an ended one largest-grants=[" + ALICE + ":"
                + Revocation.MAX_GRANTS + ", " + BOB + ":3]"), audit.lines());
    }

    @Test
    public void aLongPathIsCutWithAMarkerAndTheStoreReadsItBack() throws IOException {
        String longPath = "/users/" + "x".repeat(300);

        String label = GrantLedger.label(longPath);

        assertEquals(longPath.substring(0, 200) + "(+107)", label);
        assertTrue(GrantLedger.isLabel(label));
        assertFalse("a cut without a marker", GrantLedger.isLabel("a".repeat(201)));
        assertFalse("a marker that is not a number", GrantLedger.isLabel("a".repeat(200) + "(+x)"));
        Map<String, GrantLedger.Kept> grants = Map.of(GrantLedger.digest(longPath), new GrantLedger.Kept(List.of(5L), label));
        store.write(new RevocationStore.Kept(7L, SETTINGS, List.of(), grants));
        assertEquals(label, store.read().orElseThrow().getGrants().get(GrantLedger.digest(longPath)).getLabel());
    }

    @Test
    public void everyLabelThatLabelGivesPassesIsLabelAndTheStoreReadsItBack() throws IOException {
        String formatPair = "\uDB40\uDC01";
        List<String> awkward = List.of(
                "/" + formatPair + "a".repeat(250),
                "/" + formatPair.repeat(150) + "a".repeat(50),
                "a".repeat(199) + "\uD83D\uDE00" + "b".repeat(20),
                "a".repeat(198) + "\uD83D\uDE00" + "b".repeat(20),
                formatPair.repeat(250),
                "\u0000".repeat(300),
                "a".repeat(200),
                "a".repeat(201),
                "a".repeat(195) + "(+5)",
                "a".repeat(300) + "(+5)",
                "/users/" + "\u202e".repeat(10) + "x".repeat(300));
        Map<String, GrantLedger.Kept> grants = new java.util.TreeMap<>();
        for (String path : awkward) {
            String label = GrantLedger.label(path);
            assertTrue("isLabel accepts label(path) for a path of " + path.length() + " units: " + label,
                    GrantLedger.isLabel(label));
            grants.put(GrantLedger.digest(path), new GrantLedger.Kept(List.of(5L), label));
        }
        store.write(new RevocationStore.Kept(7L, SETTINGS, List.of(), grants));

        Map<String, GrantLedger.Kept> read = store.read().orElseThrow().getGrants();

        grants.forEach((user, held) -> assertEquals(held.getLabel(), read.get(user).getLabel()));
    }

    @Test
    public void aMarkerNeedsABodyOfAtMostTwoHundredCharactersBeforeIt() {
        assertTrue(GrantLedger.isLabel("a".repeat(150) + "(+99)"));
        assertTrue(GrantLedger.isLabel("a".repeat(200) + "(+1)"));
        assertFalse("a body of 201 characters", GrantLedger.isLabel("a".repeat(201) + "(+1)"));
        assertFalse("two markers do not make a body", GrantLedger.isLabel("a".repeat(200) + "(+1)(+x)"));
        assertFalse("a marker of more than ten digits", GrantLedger.isLabel("a".repeat(200) + "(+12345678901)"));
    }

    @Test
    public void aFullListNamesEachUserWholeOrCountsItOut() {
        revocation.load();
        String longPath = "/users/" + "x".repeat(300);
        for (int i = 0; i < 5; i++) {
            revocation.reserveGrant(longPath, WINDOW);
        }
        for (int i = 0; i < 2; i++) {
            revocation.reserveGrant(ALICE, WINDOW);
        }
        revocation.reserveGrant(BOB, WINDOW);
        for (int i = 0; i <= Revocation.MAX_ENDED; i++) {
            revocation.rememberEnded(new EndedElevation(id(i), now + 900_000L, revocation.current()), false);
        }

        // The user with the longest path does not fit whole: no item is cut in the middle, the others stay and the line counts it.
        assertEquals(List.of("WARN sudo: ENDED_LIST_FULL size=" + Revocation.MAX_ENDED
                + " every elevation is ended instead of forgetting an ended one largest-grants=[" + ALICE + ":2, " + BOB + ":1, (+1 more)]"),
                audit.lines());
    }

    @Test
    public void anAdvanceForgetsTheEndsThatItsEpochCovers() {
        revocation.load();
        revocation.rememberEnded(ended(1, now + 900_000L), true);
        EndedElevation granted = new EndedElevation(id(2), now + 900_000L, now + 5_000L);
        revocation.rememberEnded(granted, true);

        revocation.advance(SETTINGS);

        assertFalse("its epoch refuses it already", revocation.isEnded(id(1)));
        assertTrue("granted under a later epoch: still needed", revocation.isEnded(id(2)));
    }

    @Test
    public void aMergedEpochForgetsTheEndsThatItCovers() {
        revocation.load();
        revocation.rememberEnded(ended(1, now + 900_000L), false);

        revocation.merge(now + 1L);

        assertFalse(revocation.isEnded(id(1)));
    }

    @Test
    public void aFullListEndsEveryElevationInsteadOfForgettingOne() throws IOException {
        revocation.load();
        revocation.remember(SETTINGS);
        long highest = now;
        for (int i = 0; i < Revocation.MAX_ENDED; i++) {
            long epoch = now + i;
            highest = epoch;
            assertEquals(Revocation.Remember.ADDED,
                    revocation.rememberEnded(new EndedElevation(id(i), now + 900_000L, epoch), false));
        }
        assertTrue(audit.lines().isEmpty());

        Revocation.Remember outcome = revocation.rememberEnded(ended(Revocation.MAX_ENDED, now + 900_000L), false);

        assertEquals(Revocation.Remember.FULL, outcome);
        assertTrue("every elevation of the list is refused by the epoch", revocation.current() > highest);
        assertTrue(revocation.recentlyEnded(Revocation.MAX_ENDED).isEmpty());
        // An end of another node is written at the rate of the epochs of other nodes.
        now += Revocation.MERGE_WRITE_INTERVAL_MILLIS;
        revocation.flush();
        assertEquals(revocation.current(), store.read().orElseThrow().getEpoch());
        assertEquals(List.of("WARN sudo: ENDED_LIST_FULL size=" + Revocation.MAX_ENDED
                + " every elevation is ended instead of forgetting an ended one"), audit.lines());
    }

    @Test
    public void aFullListNeverMovesTheEpochBeyondWhatTheOtherNodesAccept() {
        revocation.load();
        long farthest = now + Revocation.MAX_FUTURE_MILLIS;
        for (int i = 0; i < Revocation.MAX_ENDED; i++) {
            revocation.rememberEnded(new EndedElevation(id(i), now + 900_000L, farthest), false);
        }

        assertEquals(Revocation.Remember.FULL,
                revocation.rememberEnded(new EndedElevation(id(Revocation.MAX_ENDED), now + 900_000L, farthest), false));

        assertTrue("the other nodes accept the epoch", revocation.current() <= farthest);
        assertEquals("the epoch merges on another node", Revocation.Merge.MOVED,
                new Revocation(() -> now, new RevocationStore(new KarafDataFile(folder.getRoot().toPath().resolve("other"))))
                        .merge(revocation.current()));
    }

    @Test
    public void aFullListThatOtherNodesFillAgainAndAgainWritesABoundedNumberOfAuditLines() {
        revocation.load();
        for (int round = 0; round < 15; round++) {
            for (int i = 0; i <= Revocation.MAX_ENDED; i++) {
                revocation.rememberEnded(new EndedElevation(id(round * 10_000 + i), now + 900_000L,
                        revocation.current()), false);
            }
        }

        assertTrue(audit.lines().size() + " lines", audit.lines().size() <= 10);
    }

    @Test
    public void aFullListMakesRoomFirstWithTheEndsThatNoLongerMatter() {
        revocation.load();
        for (int i = 0; i < Revocation.MAX_ENDED; i++) {
            revocation.rememberEnded(ended(i, now + 1_000L), false);
        }
        now += 1_000L + Revocation.ENDED_MARGIN_MILLIS;
        long epoch = revocation.current();

        assertEquals(Revocation.Remember.ADDED, revocation.rememberEnded(ended(Revocation.MAX_ENDED, now + 1_000L), false));

        assertEquals(epoch, revocation.current());
        assertTrue(audit.lines().isEmpty());
    }

    @Test
    public void theNewestEndsThatStillMatterAreGivenToTheOtherNodes() {
        revocation.load();
        revocation.rememberEnded(ended(0, now + 10L), false);
        for (int i = 1; i <= 30; i++) {
            revocation.rememberEnded(ended(i, now + 900_000L), false);
        }

        List<EndedElevation> newest = revocation.recentlyEnded(24);

        assertEquals(24, newest.size());
        assertEquals(id(7), newest.get(0).getId());
        assertEquals(id(30), newest.get(23).getId());
        now += 10L + Revocation.ENDED_MARGIN_MILLIS;
        assertEquals(30, revocation.recentlyEnded(Revocation.MAX_ENDED).size());
    }

    @Test
    public void anEndedElevationThatComesBackIsAuditedOnce() {
        revocation.rememberEnded(ended(1, now + 900_000L), true);

        assertTrue(revocation.claimEndedAudit(id(1)));
        assertFalse(revocation.claimEndedAudit(id(1)));
        assertFalse("not ended here", revocation.claimEndedAudit(id(2)));
    }

    @Test
    public void theStoreRefusesAnEndThatIsNotValid() throws IOException {
        KarafDataFile data = new KarafDataFile(file);
        data.write(Map.of("epoch", "5", "settings", SETTINGS, "ended." + id(1), "x.1"), "test");
        assertThrows(IOException.class, store::read);

        data.write(Map.of("epoch", "5", "settings", SETTINGS, "ended.ABC", "5.1"), "test");
        assertThrows(IOException.class, store::read);

        data.write(Map.of("epoch", "5", "settings", SETTINGS, "ended." + id(1), "0.1"), "test");
        assertThrows(IOException.class, store::read);

        data.write(Map.of("epoch", "5", "settings", SETTINGS, "ended." + id(1), "5.99999999999999999999"), "test");
        assertThrows(IOException.class, store::read);
    }

    @Test
    public void theStoreRefusesMoreEndsThanTheListHolds() throws IOException {
        Map<String, String> values = new java.util.HashMap<>(Map.of("epoch", "5", "settings", SETTINGS));
        for (int i = 0; i <= Revocation.MAX_ENDED; i++) {
            values.put("ended." + id(i), "5.1");
        }
        new KarafDataFile(file).write(values, "test");

        assertThrows(IOException.class, store::read);
    }

    @Test
    public void aStateWithEndsThatCannotBeReadEndsEveryElevationAtTheStart() throws IOException {
        new KarafDataFile(file).write(Map.of("epoch", "5", "settings", SETTINGS, "ended.x", "5.1"), "test");

        assertEquals(Optional.empty(), revocation.load());

        assertEquals(now, revocation.current());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Runs the writes that the state schedules when the test says so. */
    private static final class ManualWrites implements Revocation.WriteScheduler {
        private final List<Runnable> tasks = new java.util.ArrayList<>();
        private final List<Long> delays = new java.util.ArrayList<>();

        @Override
        public void schedule(Runnable write, long delayMillis) {
            tasks.add(write);
            delays.add(delayMillis);
        }

        void runAll() {
            List<Runnable> due = new java.util.ArrayList<>(tasks);
            tasks.clear();
            due.forEach(Runnable::run);
        }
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
