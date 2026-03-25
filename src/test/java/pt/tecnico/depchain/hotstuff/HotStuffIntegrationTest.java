package pt.tecnico.depchain.hotstuff;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import pt.tecnico.depchain.membership.Config;
import pt.tecnico.depchain.membership.Membership;

import pt.tecnico.depchain.evm.Block;
import pt.tecnico.depchain.evm.Transaction;
import pt.tecnico.depchain.evm.ExternalTransaction;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class HotStuffIntegrationTest { 
    private static final String[] IDS = {"replica1", "replica2", "replica3", "replica4"};
    private static final AtomicInteger NEXT_PORT_BASE = new AtomicInteger(20000);
    private int[] ports;

    private final List<MainLoop> activeLoops = new ArrayList<>();
    private final List<HotStuffImpl> activeReplicas = new ArrayList<>();
    private final List<Thread> activeThreads = new ArrayList<>();

    // Loads membership, keystore material, and threshold keys used by all integration tests.
    @BeforeAll
    static void setupMembership() throws Exception {
        Membership.loadCsvFile(Config.getMembershipCsv(), false);
        Membership.loadCsvFile(Config.getClientsCsv(), true);
        Membership.loadKeyStore(Config.getKeysTruststorePath(), Config.getKeyTruststorePassword());
        for (String id : IDS) {
            Membership.buildDHMacKeys(id, Membership.getPrivateKey(id));
        }
        Membership.loadThresholdGroupKey(Config.getKeysPath() + "/threshold_group.key");
        for (String id : IDS) {
            Membership.loadThresholdKeyShare(id, Config.getKeysPath() + "/threshold_share_" + id + ".key");
        }
    }

    // Assigns fresh per-test replica ports and registers them in membership.
    @BeforeEach
    void setupPorts() {
        int base = NEXT_PORT_BASE.addAndGet(10);
        ports = new int[] {base, base + 1, base + 2, base + 3};
        for (int i = 0; i < IDS.length; i++) {
            String selfAddress = Membership.getAddress(IDS[i]);
            if (selfAddress == null) {
                selfAddress = "0x" + IDS[i];
            }
            Membership.register(IDS[i], "localhost", ports[i], selfAddress);
        }
    }

    // Stops threads and loops created during the test to release resources before the next case.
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

    // Starts one replica and its main loop, tracks it for teardown, and waits for bind.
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

        Thread.sleep(300);
        return hs;
    }

    // Starts an asynchronous helper thread for long-running actions used by tests.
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

    // Defines a runnable lambda that can throw checked exceptions.
    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    // Returns the tracked MainLoop instance for the given replica id, or null if not found.
    private MainLoop findActiveLoop(String replicaId) {
        for (MainLoop loop : activeLoops) {
            if (loop.getHotStuff().getId().equals(replicaId)) {
                return loop;
            }
        }
        return null;
    }

    // Waits until every replica commits at least one entry or the timeout expires.
    private static boolean awaitCommit(List<HotStuffImpl> replicas, int timeoutSeconds) throws InterruptedException {
        return awaitLedgerSize(replicas, 1, timeoutSeconds);
    }

    // Waits until every replica reaches at least the expected ledger size or the timeout expires.
    private static boolean awaitLedgerSize(List<HotStuffImpl> replicas, int expectedEntries, int timeoutSeconds)
        throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (replicas.stream().allMatch(r -> r.getLedger().size() >= expectedEntries)) return true;
            Thread.sleep(200);
        }
        return false;
    }

    // Waits until every replica reaches at least the expected view number or the timeout expires.
    private static boolean awaitView(List<HotStuffImpl> replicas, int expectedView, int timeoutSeconds)
        throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (replicas.stream().allMatch(r -> r.getCurRound().get() >= expectedView)) return true;
            Thread.sleep(200);
        }
        return false;
    }

    // Verifies a healthy four-replica deployment commits one bootstrap command on all ledgers.
    @Test
    @Order(1)
    void testHappyPathOneRound() throws Exception {
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        HotStuffImpl r4 = startReplica("replica4", ports[3]);
        List<HotStuffImpl> all = List.of(r1, r2, r3, r4);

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

    // Verifies non-leader replicas return quickly from preparePhase without committing data.
    @Test
    @Order(2)
    void testNonLeaderIgnoresPreparePhase() throws Exception {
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
                       id + " ledger must be empty: non-leader must not initiate consensus");
        }
    }

    // Verifies a PREPARE forged from a non-leader sender is ignored.
    @Test
    @Order(3)
    void testRejectPrepareFromNonLeader() throws Exception {
        KeyPair keyPair = new KeyPair(Membership.getPublicKey("replica3"), Membership.getPrivateKey("replica3"));
        HotStuffImpl replica3 = new HotStuffImpl("replica3", keyPair);

        Node evilNode = new Node(null, "evil-command");
        QuorumCertificate genesisQC = new QuorumCertificate(null);
        MSG spoofed = new MSG("PREPARE", evilNode, genesisQC, 0, "replica2");

        replica3.onReceive(MSG.serialize(spoofed));

        assertTrue(replica3.getLedger().isEmpty(),
                   "replica3 must reject a PREPARE whose sender is not the view-0 leader");
    }

    // Verifies consensus still commits with one offline replica under f=1 fault tolerance.
    @Test
    @Order(4)
    void testFaultTolerance_OneReplicaUnreachable() throws Exception {
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        List<HotStuffImpl> running = List.of(r1, r2, r3);

        startAsync("leader-fault", () -> r1.preparePhase("FaultTest", 100));

        boolean committed = awaitCommit(running, 30);
        assertTrue(committed, "Replicas 1-3 should commit even though replica4 is offline (f=1 fault tolerance)");

        for (HotStuffImpl r : running) {
            List<Node> ledger = r.getLedger();
            assertEquals(1, ledger.size(), "Ledger of " + r.getId() + " should have exactly one committed entry");
            assertEquals("FaultTest", ledger.get(0).getCommand(), "Committed command mismatch on replica " + r.getId());
        }
    }

    // Verifies the remaining three replicas commit a second request after one replica crashes.
    @Test
    @Order(5)
    void testFaultTolerance_ReplicaKilledAfterFirstRequest() throws Exception {
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        HotStuffImpl r4 = startReplica("replica4", ports[3]);
        List<HotStuffImpl> allReplicas = List.of(r1, r2, r3, r4);

        startAsync("first-request", () -> r1.preparePhase("FirstRequest", 3000));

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

        r4.shutdown();
        MainLoop replica4Loop = activeLoops.get(3);
        replica4Loop.stop();
        System.out.println("REPLICA4 CRASHED to simulate failure after first request");
        replica4Loop.awaitTermination(3, TimeUnit.SECONDS);
        activeLoops.remove(replica4Loop);

        startAsync("second-request", () -> r2.preparePhase("SecondRequest", 100));

        List<HotStuffImpl> remainingReplicas = List.of(r1, r2, r3);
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

    // Verifies the protocol progresses after the initial leader crashes following command one.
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

        r1.shutdown();
        MainLoop replica1Loop = findActiveLoop("replica1");
        assertNotNull(replica1Loop, "Expected replica1 MainLoop to be active before crash");
        replica1Loop.stop();
        replica1Loop.awaitTermination(3, TimeUnit.SECONDS);
        activeLoops.remove(replica1Loop);

        startAsync("second-command", () -> r2.preparePhase("SecondCommand", 100));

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

    // Verifies duplicate DECIDE delivery does not append a second entry for an already decided view.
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
        MSG fakeDecide = new MSG("DECIDE", null, new QuorumCertificate(null), 0, "replica1");
        byte[] fakeBytes = MSG.serialize(fakeDecide);

        r2.onReceive(fakeBytes);
        Thread.sleep(200);

        assertEquals(1, r2.getLedger().size(), "Ledger must remain at 1 after a duplicate DECIDE for view 0");
    }

    // Verifies preparePhase exits quickly with a null command and does not commit any entry.
    @Test
    @Order(8)
    void testNullCommandExitsImmediately() throws Exception {
        KeyPair kp = new KeyPair(Membership.getPublicKey("replica1"), Membership.getPrivateKey("replica1"));
        HotStuffImpl r1 = new HotStuffImpl("replica1", kp);

        long start = System.currentTimeMillis();
        r1.preparePhase(null, 5000);
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(elapsed < 1000, "preparePhase(null) must return immediately (took " + elapsed + " ms)");
        assertTrue(r1.getLedger().isEmpty(), "Ledger must be empty after a null-command preparePhase call");
        r1.shutdown();
    }

    // Verifies a PREPARE with a null node from the leader is rejected without ledger changes.
    @Test
    @Order(9)
    void testPrepareWithNullNodeIsRejected() throws Exception {
        KeyPair kp = new KeyPair(Membership.getPublicKey("replica2"), Membership.getPrivateKey("replica2"));
        HotStuffImpl r2 = new HotStuffImpl("replica2", kp);

        MSG badPrepare = new MSG("PREPARE", null, new QuorumCertificate(null), 0, "replica1");
        r2.onReceive(MSG.serialize(badPrepare));

        Thread.sleep(200);
        assertTrue(r2.getLedger().isEmpty(), "replica2 must reject a PREPARE with a null node");
        r2.shutdown();
    }

    @Test
    @Order(10)
    void replicasRejectBadlyOrderedBlockFromByzantineLeader() throws Exception {
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        HotStuffImpl r4 = startReplica("replica4", ports[3]);
        List<HotStuffImpl> replicas = List.of(r1, r2, r3, r4);

        // Create two transactions with the same sender but out of order
        Transaction tx1 = ExternalTransaction.fromGenesis("0xA1", "0xB1", 1000L, 21_000L, 1L, 0L); // Nonce = 0
        Transaction tx2 = ExternalTransaction.fromGenesis("0xA1", "0xB1", 2000L, 21_000L, 1L, 1L); // Nonce = 1

        // Byzantine leader (replica1) creates a block with transactions in the wrong order (tx2 before tx1)
        List<Transaction> badlyOrderedTxs = List.of(tx2, tx1);

        // Extract the previous block from the ledger
        Block prev = null;
        if (!r1.getLedger().isEmpty()) {
            Node lastNode = r1.getLedger().get(r1.getLedger().size() - 1);
            JsonObject decodedCommand = r1.decodeBlockCommand(lastNode.getCommand());
            prev = r1.extractBlock(decodedCommand);
        }
        String previousHash = prev != null ? prev.getHash() : "0";

        Block invalidBlock = new Block(1L, "block-1-invalid-order", previousHash, badlyOrderedTxs, "");

        // Replica1 (leader) proposes the block
        System.out.println("[LEADER replica1] Proposing block with invalid transaction order: " + badlyOrderedTxs);

        // Replicas validate the block
        boolean isValidReplica2 = r2.isLeaderProposalValid(invalidBlock);
        boolean isValidReplica3 = r3.isLeaderProposalValid(invalidBlock);
        boolean isValidReplica4 = r4.isLeaderProposalValid(invalidBlock);

        // Assert that all replicas reject the block
        assertFalse(isValidReplica2, "Replica2 should reject the block with invalid transaction order");
        assertFalse(isValidReplica3, "Replica3 should reject the block with invalid transaction order");
        assertFalse(isValidReplica4, "Replica4 should reject the block with invalid transaction order");
    }

    @Test
    @Order(11)
    void replicasRejectBlockWithSameNonceButWronglySortedGasLimit() throws Exception {
        HotStuffImpl r1 = startReplica("replica1", ports[0]);
        HotStuffImpl r2 = startReplica("replica2", ports[1]);
        HotStuffImpl r3 = startReplica("replica3", ports[2]);
        HotStuffImpl r4 = startReplica("replica4", ports[3]);
        List<HotStuffImpl> replicas = List.of(r1, r2, r3, r4);

        // Create two transactions with the same sender and nonce but different gas limits
        Transaction tx1 = ExternalTransaction.fromGenesis("0xA1", "0xB1", 1000L, 21_000L, 1L, 0L); // Gas limit = 21,000
        Transaction tx2 = ExternalTransaction.fromGenesis("0xA1", "0xB1", 1000L, 30_000L, 1L, 0L); // Gas limit = 30,000

        // Byzantine leader (replica1) creates a block with transactions in the wrong order (tx1 before tx2)
        List<Transaction> badlyOrderedTxs = List.of(tx1, tx2);

        // Extract the previous block from the ledger
        Block prev = null;
        if (!r1.getLedger().isEmpty()) {
            Node lastNode = r1.getLedger().get(r1.getLedger().size() - 1);
            JsonObject decodedCommand = r1.decodeBlockCommand(lastNode.getCommand());
            prev = r1.extractBlock(decodedCommand);
        }
        String previousHash = prev != null ? prev.getHash() : "0";

        Block invalidBlock = new Block(1L, "block-1-invalid-gaslimit-order", previousHash, badlyOrderedTxs, "");

        // Replica1 (leader) proposes the block
        System.out.println("[LEADER replica1] Proposing block with invalid gas limit order: " + badlyOrderedTxs);

        // Replicas validate the block
        boolean isValidReplica2 = r2.isLeaderProposalValid(invalidBlock);
        boolean isValidReplica3 = r3.isLeaderProposalValid(invalidBlock);
        boolean isValidReplica4 = r4.isLeaderProposalValid(invalidBlock);

        // Assert that all replicas reject the block
        assertFalse(isValidReplica2, "Replica2 should reject the block with invalid gas limit order");
        assertFalse(isValidReplica3, "Replica3 should reject the block with invalid gas limit order");
        assertFalse(isValidReplica4, "Replica4 should reject the block with invalid gas limit order");
    }
}
