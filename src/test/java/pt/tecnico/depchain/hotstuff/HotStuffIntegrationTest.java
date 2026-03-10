package pt.tecnico.depchain.hotstuff;

import static org.junit.jupiter.api.Assertions.*;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import pt.tecnico.depchain.membership.Membership;

/**
 * Integration tests for the HotStuff consensus protocol.
 *
 * Tests run replicas in-process (same JVM) using real UDP sockets on
 * localhost. Each test starts its own set of HotStuffImpl + MainLoop
 * instances, triggers the bootstrap command, and then asserts on the
 * ledgers that get populated after a successful consensus round.
 *
 * NOTE: HotStuffTest.java (in the main source tree) is the original,
 * legacy test stub; it is broken by design (getHotStuffInstance()
 * returns null in the test process because replicas live in child
 * JVMs). This class supersedes it.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class HotStuffIntegrationTest {
    // Paths mirror those used by HotStuffReplicaLauncher (relative to project
    // root).
    private static final String CSV_PATH = "src/main/java/pt/tecnico/depchain/membership/membership.csv";
    private static final String KS_PATH = "src/main/java/pt/tecnico/depchain/keys/truststore.jks";
    private static final String KS_PASS = "changeit";
    private static final String KEYS_PATH = "src/main/java/pt/tecnico/depchain/keys";

    private static final String[] IDS = {"replica1", "replica2", "replica3", "replica4"};
    private static final AtomicInteger NEXT_PORT_BASE = new AtomicInteger(20000);
    private int[] ports;

    /**
     * Active MainLoops started by the current test — stopped in @AfterEach so
     * UDP ports are released before the next test binds them.
     */
    private final List<MainLoop> activeLoops = new ArrayList<>();
    private final List<HotStuffImpl> activeReplicas = new ArrayList<>();
    private final List<Thread> activeThreads = new ArrayList<>();

    // -----------------------------------------------------------------------
    // Lifecycle
    // -----------------------------------------------------------------------

    /**
     * Load membership (CSV + JKS) and pre-compute ECDH symmetric MAC keys for
     * all replicas once for the entire test class. Membership is a static
     * singleton so this is safe across all tests in the class.
     */
    @BeforeAll
    static void setupMembership() throws Exception {
        Membership.loadCsvFile(CSV_PATH, false);
        Membership.loadKeyStore(KS_PATH, KS_PASS);
        for (String id : IDS) {
            Membership.buildDHMacKeys(id, Membership.getPrivateKey(id));
        }
        // Load threshold signature keys
        Membership.loadThresholdGroupKey(KEYS_PATH + "/threshold_group.key");
        for (String id : IDS) {
            Membership.loadThresholdKeyShare(id, KEYS_PATH + "/threshold_share_" + id + ".key");
        }
    }

    /**
     * Assign fresh ports per test and update membership so old in-flight packets
     * from previous tests cannot hit new replicas.
     */
    @BeforeEach
    void setupPorts() {
        int base = NEXT_PORT_BASE.addAndGet(10);
        ports = new int[] {base, base + 1, base + 2, base + 3};
        for (int i = 0; i < IDS.length; i++) {
            Membership.register(IDS[i], "localhost", ports[i]);
        }
    }

    /**
     * Stop every MainLoop started by the current test and wait for its executor
     * threads to actually finish before returning, so UDP ports are fully
     * released before the next test binds them.
     */
    @AfterEach
    void teardown() throws InterruptedException {
        for (Thread t : activeThreads) {
            t.interrupt();
        }
        for (Thread t : activeThreads) {
            t.join(2000);
        }

        for (HotStuffImpl replica : activeReplicas) {
            replica.shutdown();
        }
        for (MainLoop ml : activeLoops) {
            ml.stop();
        }
        for (MainLoop ml : activeLoops) {
            ml.awaitTermination(3, TimeUnit.SECONDS);
        }
        activeThreads.clear();
        activeReplicas.clear();
        activeLoops.clear();
        Thread.sleep(100);
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    /**
     * Creates a HotStuffImpl for {@code id}, starts its MainLoop on {@code port},
     * registers it for teardown, and waits 300 ms for the socket to bind.
     */
    private HotStuffImpl startReplica(String id, int port) throws Exception {
        PrivateKey privateKey = Membership.getPrivateKey(id);
        PublicKey publicKey = Membership.getPublicKey(id);
        KeyPair keyPair = new KeyPair(publicKey, privateKey);

        HotStuffImpl hs = new HotStuffImpl(id, keyPair);
        MainLoop ml = new MainLoop(hs, port);
        Thread t = new Thread(ml, "mainloop-" + id);
        t.setDaemon(true);
        t.start();
        activeReplicas.add(hs);
        activeLoops.add(ml);

        Thread.sleep(300);  // let the socket bind before sending messages
        return hs;
    }

    private Thread startAsync(String name, ThrowingRunnable action) {
        Thread t = new Thread(() -> {
            try {
                action.run();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }, name);
        t.setDaemon(true);
        t.start();
        activeThreads.add(t);
        return t;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private MainLoop findActiveLoop(String replicaId) {
        for (MainLoop loop : activeLoops) {
            if (loop.getHotStuff().getId().equals(replicaId)) {
                return loop;
            }
        }
        return null;
    }

    /**
     * Polls all supplied replicas until every ledger has at least one entry,
     * or {@code timeoutSeconds} elapses.
     *
     * @return {@code true} if all replicas committed before the deadline
     */
    private static boolean awaitCommit(List<HotStuffImpl> replicas, int timeoutSeconds) throws InterruptedException {
        return awaitLedgerSize(replicas, 1, timeoutSeconds);
    }

    /**
     * Polls all supplied replicas until every ledger has at least
     * {@code expectedEntries} committed entries, or {@code timeoutSeconds}
     * elapses.
     */
    private static boolean awaitLedgerSize(List<HotStuffImpl> replicas, int expectedEntries, int timeoutSeconds)
        throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (replicas.stream().allMatch(r -> r.getLedger().size() >= expectedEntries)) return true;
            Thread.sleep(200);
        }
        return false;
    }

    private static boolean awaitView(List<HotStuffImpl> replicas, int expectedView, int timeoutSeconds)
        throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (replicas.stream().allMatch(r -> r.getCurRound().get() >= expectedView)) return true;
            Thread.sleep(200);
        }
        return false;
    }

    // -----------------------------------------------------------------------
    // Tests
    // -----------------------------------------------------------------------

    /**
     * T1 — Happy path: one full consensus round with all 4 replicas healthy.
     *
     * Expected outcome: all 4 ledgers contain exactly one entry whose command
     * matches the bootstrapped value.
     */
    @Test
    @Order(1)
    void testHappyPathOneRound() throws Exception {
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        HotStuffImpl r4 = startReplica("replica4", ports[3]);
        List<HotStuffImpl> all = List.of(r1, r2, r3, r4);

        // preparePhase is blocking — run it on a daemon thread so the test
        // thread can poll the ledgers concurrently.
        startAsync("leader-bootstrap", () -> r1.preparePhase("Bootstrap command", 3000));

        boolean committed = awaitCommit(all, 30);
        assertTrue(committed, "All 4 replicas should commit within 30 seconds");

        for (HotStuffImpl r : all) {
            List<Node> ledger = r.getLedger();
            assertEquals(1, ledger.size(), "Ledger of " + r.getId() + " should have exactly one committed entry");
            assertEquals("Bootstrap command", ledger.get(0).getCommand(),
                         "Committed command mismatch on replica " + r.getId());
        }
    }

    /**
     * T2 — Non-leader replicas ignore preparePhase.
     *
     * For view 0, replica1 is the leader (members are sorted: the first element
     * of {replica1, replica2, replica3, replica4} at index 0 % 4 = 0 is replica1).
     * Calling preparePhase on replicas 2-4 must return immediately (isLeader guard)
     * without committing anything or blocking.
     */
    @Test
    @Order(2)
    void testNonLeaderIgnoresPreparePhase() throws Exception {
        // No MainLoop or network activity — the isLeader guard exits before any I/O.
        for (int i = 1; i < IDS.length; i++) {
            String id = IDS[i];
            KeyPair keyPair = new KeyPair(Membership.getPublicKey(id), Membership.getPrivateKey(id));
            HotStuffImpl replica = new HotStuffImpl(id, keyPair);

            long start = System.currentTimeMillis();
            replica.preparePhase("ignored", 100);
            long elapsed = System.currentTimeMillis() - start;

            assertTrue(elapsed < 1000, id + ".preparePhase() must return immediately for a non-leader "
                                           + "(took " + elapsed + " ms)");
            assertTrue(replica.getLedger().isEmpty(),
                       id + " ledger must be empty — non-leader must not initiate consensus");
        }
    }

    /**
     * T3 — Spoofed PREPARE from a non-leader is silently rejected.
     *
     * The view-0 leader is replica1. A PREPARE message whose 'from' field is
     * replica2 must be discarded by handlePrepare without touching the ledger.
     * onReceive is public and accepts raw serialised MSG bytes, so no network
     * infrastructure is needed for this test.
     */
    @Test
    @Order(3)
    void testRejectPrepareFromNonLeader() throws Exception {
        KeyPair keyPair = new KeyPair(Membership.getPublicKey("replica3"), Membership.getPrivateKey("replica3"));
        HotStuffImpl replica3 = new HotStuffImpl("replica3", keyPair);

        // Craft a PREPARE message fraudulently attributed to replica2 (not the
        // view-0 leader), carrying a freshly created genesis-level node.
        Node evilNode = new Node(null, "evil-command");
        QuorumCertificate genesisQC = new QuorumCertificate(null);
        MSG spoofed = new MSG("PREPARE", evilNode, genesisQC, 0, "replica2");

        // Deliver directly — no network needed.
        replica3.onReceive(MSG.serialize(spoofed));

        assertTrue(replica3.getLedger().isEmpty(),
                   "replica3 must reject a PREPARE whose sender is not the view-0 leader");
    }

    /**
     * T4 — Fault tolerance: consensus succeeds with one replica silent (f = 1).
     *
     * replica4 is intentionally not started (port 9004 unbound). The three
     * remaining replicas must still achieve quorum (n − f = 4 − 1 = 3) and
     * commit the command.
     *
     * Timing note: StubbornLink retries MAX_RETRIES (15) times per destination.
     * Using a 100 ms per-message timeout caps the wasted time on unreachable
     * replica4 to ≈ 15 x 100 ms x 4 phases = 6 s.
     */
    @Test
    @Order(4)
    void testFaultTolerance_OneReplicaUnreachable() throws Exception {
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        // replica4 (port 9004) deliberately not started.
        List<HotStuffImpl> running = List.of(r1, r2, r3);

        startAsync("leader-fault", () -> {
            // Short timeout per message so failed retries to replica4 don't
            // stall the test for too long.
            r1.preparePhase("FaultTest", 100);
        });

        boolean committed = awaitCommit(running, 30);
        assertTrue(committed, "Replicas 1-3 should commit even though replica4 is offline (f=1 fault tolerance)");

        for (HotStuffImpl r : running) {
            List<Node> ledger = r.getLedger();
            assertEquals(1, ledger.size(), "Ledger of " + r.getId() + " should have exactly one committed entry");
            assertEquals("FaultTest", ledger.get(0).getCommand(), "Committed command mismatch on replica " + r.getId());
        }
    }

    /**
     * T5 — Fault tolerance: one replica killed after the first request.
     *
     * After the first client request is successfully committed, one replica is
     * killed. The system should still process a second client request successfully.
     */
    @Test
    @Order(5)
    void testFaultTolerance_ReplicaKilledAfterFirstRequest() throws Exception {
        // Start all 4 replicas
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        HotStuffImpl r4 = startReplica("replica4", ports[3]);
        List<HotStuffImpl> allReplicas = List.of(r1, r2, r3, r4);

        // First client request
        startAsync("first-request", () -> r1.preparePhase("FirstRequest", 3000));

        // Wait for the first request to be committed
        boolean firstCommitted = awaitCommit(allReplicas, 30);
        assertTrue(firstCommitted, "All 4 replicas should commit the first request");

        for (HotStuffImpl r : allReplicas) {
            List<Node> ledger = r.getLedger();
            assertEquals(1, ledger.size(),
                         "Ledger of " + r.getId() + " should have exactly one committed entry after the first request");
            assertEquals("FirstRequest", ledger.get(0).getCommand(),
                         "Committed command mismatch on replica " + r.getId() + " after the first request");
        }

        boolean movedToViewOne = awaitView(allReplicas, 1, 10);
        assertTrue(
            movedToViewOne,
            "All replicas should advance to view 1 after committing the first request before starting the next round");

        // Kill one replica (e.g., replica4)
        r4.shutdown();
        MainLoop replica4Loop = activeLoops.get(3);  // Assuming replica4 is the 4th in the list
        replica4Loop.stop();
        System.out.println("REPLICA4 CRASHED to simulate failure after first request");
        replica4Loop.awaitTermination(3, TimeUnit.SECONDS);
        activeLoops.remove(replica4Loop);

        // Second client request
        startAsync("second-request", () -> {
            // Keep per-send timeout short so retries to the crashed replica do not block the healthy quorum path.
            r2.preparePhase("SecondRequest", 100);
        });

        // Wait for the second request to be committed
        List<HotStuffImpl> remainingReplicas = List.of(r1, r2, r3);  // Exclude replica4
        boolean secondCommitted = awaitLedgerSize(remainingReplicas, 2, 30);
        assertTrue(secondCommitted, "Remaining 3 replicas should commit the second request");

        for (HotStuffImpl r : remainingReplicas) {
            List<Node> ledger = r.getLedger();
            assertEquals(
                2, ledger.size(),
                "Ledger of " + r.getId() + " should have exactly two committed entries after the second request");
            assertEquals("SecondRequest", ledger.get(1).getCommand(),
                         "Committed command mismatch on replica " + r.getId() + " after the second request");
        }
    }

    /**
     * T6 - Fault tolerance: the leader of the first command crashes right after
     * command 1 commits.
     *
     * View 0 leader is replica1. After command 1 commits, replica1 is killed.
     * The remaining replicas should move to view 1 (leader replica2) and still
     * commit command 2.
     */
    @Test
    @Order(6)
    void testFaultTolerance_LeaderDiesAfterFirstCommand() throws Exception {
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        HotStuffImpl r4 = startReplica("replica4", ports[3]);
        List<HotStuffImpl> allReplicas = List.of(r1, r2, r3, r4);

        startAsync("first-command", () -> r1.preparePhase("FirstCommand", 3000));

        boolean firstCommitted = awaitLedgerSize(allReplicas, 1, 30);
        assertTrue(firstCommitted, "All 4 replicas should commit the first command before the leader crash");

        boolean movedToViewOne = awaitView(allReplicas, 1, 10);
        assertTrue(movedToViewOne, "Replicas should advance to view 1 after the first command commit");

        // Crash the first-round leader (replica1).
        r1.shutdown();
        MainLoop replica1Loop = findActiveLoop("replica1");
        assertNotNull(replica1Loop, "Expected replica1 MainLoop to be active before crash");
        replica1Loop.stop();
        replica1Loop.awaitTermination(3, TimeUnit.SECONDS);
        activeLoops.remove(replica1Loop);

        startAsync("second-command", () -> {
            // In view 1, leader should be replica2.
            r2.preparePhase("SecondCommand", 100);
        });

        List<HotStuffImpl> remainingReplicas = List.of(r2, r3, r4);
        boolean secondCommitted = awaitLedgerSize(remainingReplicas, 2, 30);
        assertTrue(secondCommitted, "Remaining replicas should commit the second command after leader1 crashes");

        for (HotStuffImpl r : remainingReplicas) {
            List<Node> ledger = r.getLedger();
            assertEquals(2, ledger.size(), "Ledger of " + r.getId() + " should have two committed entries");
            assertEquals("SecondCommand", ledger.get(1).getCommand(),
                         "Committed command mismatch on replica " + r.getId() + " after command 2");
        }
    }

    /**
     * T7 — decidedViews guard: a duplicate DECIDE for an already-committed view
     * must not cause a second ledger entry.
     *
     * After a full happy-path round we inject a second DECIDE message for view 0
     * directly into one replica via onReceive(). The ledger must stay at size 1.
     */
    @Test
    @Order(7)
    void testDecideIsIdempotent_duplicateDecide() throws Exception {
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        HotStuffImpl r4 = startReplica("replica4", ports[3]);
        List<HotStuffImpl> all = List.of(r1, r2, r3, r4);

        startAsync("leader", () -> r1.preparePhase("IdempotentCommand", 3000));

        assertTrue(awaitCommit(all, 30), "All replicas should commit once");
        // Capture the DECIDE message bytes that r1 already processed.
        // We synthesise it from scratch: a DECIDE with view=0 and no justification
        // is sufficient to hit handleDecide because the decidedViews guard fires first.
        MSG fakeDecide = new MSG("DECIDE", null, new QuorumCertificate(null), 0, "replica1");
        byte[] fakeBytes = MSG.serialize(fakeDecide);

        // Inject the duplicate directly into r2.
        r2.onReceive(fakeBytes);
        Thread.sleep(200);  // give any async processing time to run

        assertEquals(1, r2.getLedger().size(), "Ledger must remain at 1 after a duplicate DECIDE for view 0");
    }

    /**
     * T8 — preparePhase(null) must return immediately without blocking or committing.
     *
     * The null-command guard was already present before our changes but is exercised
     * explicitly here to confirm it does not regress.
     */
    @Test
    @Order(8)
    void testNullCommandExitsImmediately() throws Exception {
        KeyPair kp = new KeyPair(Membership.getPublicKey("replica1"), Membership.getPrivateKey("replica1"));
        HotStuffImpl r1 = new HotStuffImpl("replica1", kp);

        long start = System.currentTimeMillis();
        r1.preparePhase(null, 5000);
        long elapsed = System.currentTimeMillis() - start;

        // Must return well before the 5-second phase timeout.
        assertTrue(elapsed < 1000, "preparePhase(null) must return immediately (took " + elapsed + " ms)");
        assertTrue(r1.getLedger().isEmpty(), "Ledger must be empty after a null-command preparePhase call");
        r1.shutdown();
    }

    /**
     * T9 — safeNode rejects a PREPARE whose node is null.
     *
     * A crafted PREPARE carrying a null node from the legitimate leader must be
     * silently dropped; the ledger stays empty.
     */
    @Test
    @Order(9)
    void testPrepareWithNullNodeIsRejected() throws Exception {
        KeyPair kp = new KeyPair(Membership.getPublicKey("replica2"), Membership.getPrivateKey("replica2"));
        HotStuffImpl r2 = new HotStuffImpl("replica2", kp);

        // replica1 is the view-0 leader — craft a PREPARE with node=null from it.
        MSG badPrepare = new MSG("PREPARE", null, new QuorumCertificate(null), 0, "replica1");
        r2.onReceive(MSG.serialize(badPrepare));

        Thread.sleep(200);
        assertTrue(r2.getLedger().isEmpty(), "replica2 must reject a PREPARE with a null node");
        r2.shutdown();
    }
}
