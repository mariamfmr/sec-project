package pt.tecnico.depchain.hotstuff;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.typeadapters.RuntimeTypeAdapterFactory;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.*;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import pt.tecnico.depchain.client.ClientCommand;
import pt.tecnico.depchain.client.ClientReply;
import pt.tecnico.depchain.client.ClientRequest;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.crypto.ThresholdCrypto;
import pt.tecnico.depchain.evm.Block;
import pt.tecnico.depchain.evm.Blockchain;
import pt.tecnico.depchain.evm.Transaction;
import pt.tecnico.depchain.evm.TxResult;
import pt.tecnico.depchain.evm.ContractTransaction;
import pt.tecnico.depchain.evm.ExternalTransaction;
import pt.tecnico.depchain.membership.Membership;
import pt.tecnico.depchain.network.AuthenticatedPerfectLink;
import threshsig.SigShare;

public class HotStuffImpl {
    private final List<Node> ledger = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, MSG> messages = new ConcurrentHashMap<>();
    private final Map<String, Node> blocksById = new ConcurrentHashMap<>();
    private final AtomicInteger curRound = new AtomicInteger(0);
    private final String id;
    private final PrivateKey privKey;
    private final List<String> members;
    private final Map<String, String> hosts;
    private final Map<String, Integer> ports;
    private final Map<String, String> clientHosts;
    private final Map<String, Integer> clientPorts;
    private final int n;
    private final int f;
    private final Blockchain blockchain;
    private final Gson gson = new GsonBuilder()
    .registerTypeAdapterFactory(
        RuntimeTypeAdapterFactory.of(Transaction.class, "type") // Field to differentiate types
            .registerSubtype(ExternalTransaction.class, "ExternalTransaction")
            .registerSubtype(ContractTransaction.class, "ContractTransaction")
    )
    .create();

    // Phase constants
    private static final String PHASE_PREPARE = "PREPARE";
    private static final String PHASE_PRECOMMIT = "PRECOMMIT";
    private static final String PHASE_COMMIT = "COMMIT";
    private static final String PHASE_DECIDE = "DECIDE";
    private static final String PHASE_PREPARE_VOTE = "PREPARE_VOTE";
    private static final String PHASE_PRECOMMIT_VOTE = "PRECOMMIT_VOTE";
    private static final String PHASE_COMMIT_VOTE = "COMMIT_VOTE";
    private static final String PHASE_NEW_VIEW = "NEW_VIEW";
    private static final String BLOCK_CMD_PREFIX = "BLOCKCMD::";
    private static final String NONCE_QUERY_PREFIX = "READ_NONCE::";
    private static final int LEADER_MAX_BATCH_REQUESTS = 200;
    private static final long LEADER_MAX_BLOCK_GAS_LIMIT = 500_000L;
    private static final long LEADER_BLOCK_TIMEOUT_MS = 2000;

    // Timeout management with exponential backoff
    private long currentTimeoutMs = 2000;              // Initial timeout: 2 seconds
    private static final long MIN_TIMEOUT_MS = 2000;   // 2 seconds
    private static final long MAX_TIMEOUT_MS = 60000;  // 60 seconds max

    // Replica-side "wait for leader message" tracking
    private volatile String expectedLeaderMessageType = PHASE_PREPARE;
    private volatile int expectedLeaderMessageView = 0;
    private volatile long expectedLeaderMessageSinceMs = System.currentTimeMillis();

    // Control the lifecycle of the replicas
    private volatile boolean isActive = false;  
    private volatile boolean running = true;
    private final AtomicInteger interruptToken = new AtomicInteger(0);

    // Threads to handle commands and monitor timeouts
    private Thread commandProcessorThread;
    private Thread replicaPhaseTimeoutMonitorThread;

    // Client requests
    private final Set<String> seenClientRequests = ConcurrentHashMap.newKeySet();
    private final BlockingQueue<ClientRequest> requestQueue = new LinkedBlockingQueue<>();
    private Map<Integer, String> storedProposals = new ConcurrentHashMap<>();  // View -> Proposal

    // Mempool: local transaction pool managed by consensus layer (not blockchain)
    private final Mempool mempool = new Mempool();

    // Each view is decided at most once
    private final Set<Integer> decidedViews = ConcurrentHashMap.newKeySet();

    // Only one preparePhase invocation per view
    private final Set<Integer> activeLeaderViews = ConcurrentHashMap.newKeySet();
    private final Map<Integer, Set<MSG>> newViewVotes = new ConcurrentHashMap<>();

    // Store QCs for each phase
    private QuorumCertificate prepareQC;
    private QuorumCertificate precommitQC;
    private QuorumCertificate commitQC;
    private QuorumCertificate highQC;
    private QuorumCertificate lockedQC = null;

    /**
     * HotStuffImp is responsible for Algorithm 2 of the HotStuff consensus protocol.
     * It manages the state of the replica, processes client commands, and handles 
     * all protocol phases.
     */
    public HotStuffImpl(String id, KeyPair keyPair) {
        this.id = id;
        this.privKey = keyPair.getPrivate();

        this.members = new ArrayList<>(Membership.getReplicaMembersPorts().keySet());
        Collections.sort(this.members);
        this.ports = Membership.getReplicaMembersPorts();
        this.hosts = Membership.getReplicaMembersHosts();
        this.clientHosts = Membership.getClientMembersHosts();
        this.clientPorts = Membership.getClientMembersPorts();
        this.n = members.size();
        this.f = (n - 1) / 3;
        this.blockchain = new Blockchain(id);

        // Send NEW_VIEW for view 0
        initViewZero();

        // Process client commands
        startCommandProcessor();

        // Monitor replica-side timeout while waiting for leader messages
        startReplicaPhaseTimeoutMonitor();
    }

    // Updates the expected leader message type and view
    private void updateExpectedLeaderMessage(String messageType, int viewNumber) {
        expectedLeaderMessageType = messageType;
        expectedLeaderMessageView = viewNumber;
        expectedLeaderMessageSinceMs = System.currentTimeMillis();
    }

    public String getId() { return id; }

    public AtomicInteger getCurRound() { return curRound; }

    public PrivateKey getPrivateKey() { return privKey; }

    public boolean isLeader(int view) { return id.equals(currentLeaderId(view)); }

    public String currentLeaderId(int view) { return members.get(view % n); }

    public List<Node> getLedger() { return Collections.unmodifiableList(ledger); }

    /**
     * Line 2-6: Leader's prepare phase with timeout
     */
    public void preparePhase(String command, int timeoutMs) throws Exception {
        if (!running) {
            return;
        }
        if (!isLeader(curRound.get())) return;
        if (command == null) return;
        isActive = true;

        int view = curRound.get();
        System.out.println("[LEADER" + id + "] Starting prepare phase for view " + view + " with command: " + command +
                           " (timeout: " + currentTimeoutMs + "ms)");

        // For view 0: highQC is set by onReceive before calling preparePhase (or initialised here)
        if (view == 0) {
            if (highQC == null) {
                highQC = new QuorumCertificate(null);
                System.out.println("[LEADER" + id + "] View 0: no new-view messages, starting with empty highQC");
            } else {
                System.out.println("[LEADER" + id +
                                   "] View 0: using existing highQC with viewNumber: " + highQC.getViewNumber());
            }
        }

        // Line 5: createLeaf(highQC.node, client's command)
        Node curProposal = new Node(highQC.getNode(), command);
        System.out.println("[LEADER" + id + "] Created proposal node with id " + curProposal.getId() + " and parent " +
                           (highQC.getNode() != null ? highQC.getNode().getId() : "GENESIS"));

        // Line 6: broadcast Msg(prepare, curProposal, highQC)
        MSG msg = new MSG(PHASE_PREPARE, curProposal, highQC, view, id);
        broadcast(MSG.serialize(msg), timeoutMs);

        // After broadcasting PREPARE, wait for quorum of PREPARE votes
        preCommitPhase();
    }

    /**
     * Line 7-10: Replica handles PREPARE message
     */
    private void handlePrepare(MSG msg) throws Exception {
        if (msg == null) return;

        // Line 8: verify message from leader(curView)
        if (!msg.getFrom().equals(currentLeaderId(curRound.get()))) {
            System.err.println("[REPLICA" + id + "] Ignoring PREPARE from non-leader: " + msg.getFrom());
            return;
        }

        if (msg.getNode() == null) {
            System.err.println("[REPLICA" + id + "] Received PREPARE with null node from " + msg.getFrom() +
                               " for view " + msg.getViewNumber());
            return;
        }

        System.out.println("[REPLICA" + id + "] Received PREPARE from leader " + msg.getFrom() + " for node " +
                           msg.getNode().getId());
        isActive = true;

        // Validate the command before storing
        String command = msg.getNode().getCommand();
        if (command == null) {
            System.err.println("[REPLICA" + id + "] Received PREPARE with null command for view " +
                               msg.getViewNumber());
            return;
        }

        System.out.println("[REPLICA" + id + "] Storing proposal for view " + msg.getViewNumber() + ": " + command);

        JsonObject proposedPayload = decodeBlockCommand(command);
        System.out.println("[REPLICA" + id + "] Decoded proposed payload: " + proposedPayload);
        if (proposedPayload != null) {
            Block proposedBlock = extractBlock(proposedPayload);
            if (!isLeaderProposalValid(proposedBlock)) {
                System.err.println("[REPLICA" + id + "] Rejecting PREPARE: leader proposed invalid or unknown transactions");
                nextView();
                return;
            }
        }

        storedProposals.put(msg.getViewNumber(), command);    
        blocksById.put(msg.getNode().getId(), msg.getNode());

        // Line 9: if m.node extends from m.justify.node ∧ safeNode(m.node, m.justify)
        // Special case: for genesis (parent == null && justify.node == null), allow extension
        Node proposalParent = msg.getNode().getParent();
        Node justifyNode = msg.getJustification() != null ? msg.getJustification().getNode() : null;

        boolean extendsFromJustify = false;
        if (proposalParent == null && justifyNode == null) {
            // Genesis case: both are null, extension is valid
            extendsFromJustify = true;
        } else if (proposalParent != null && proposalParent.equals(justifyNode)) {
            // Normal case: proposal extends from QC's node
            extendsFromJustify = true;
        }

        if (extendsFromJustify && safeNode(msg.getNode(), msg.getJustification())) {
            // Line 10: send voteMsg(prepare, m.node, ⊥) to leader(curView)
            MSG voteMsg = new MSG(PHASE_PREPARE_VOTE, msg.getNode(), null, msg.getViewNumber(), id);

            // Threshold-sign the canonical vote content
            SigShare sigShare =
                ThresholdCrypto.sign(MSG.voteContentBytes(PHASE_PREPARE_VOTE, msg.getNode(), msg.getViewNumber()),
                                     Membership.getThresholdKeyShare(id));
            voteMsg.setPartialSignature(ThresholdCrypto.sigShareToBytes(sigShare));

            sendTo(currentLeaderId(curRound.get()), MSG.serialize(voteMsg), 500);
            updateExpectedLeaderMessage(PHASE_PRECOMMIT, msg.getViewNumber());
            System.out.println("[REPLICA" + id + "] Sent PREPARE_VOTE to leader");
        } else {
            System.out.println("[REPLICA" + id + "] Rejected PREPARE: extension check failed or unsafe node");
        }
    }

    /**
     * Line 11-14: Leader waits for PREPARE votes with timeout and broadcasts PRE-COMMIT
     */
    private void preCommitPhase() throws Exception {
        if (!isLeader(curRound.get())) return;

        int view = curRound.get();
        System.out.println("[LEADER" + id + "] Waiting for PREPARE vote quorum for view " + view +
                           " (timeout: " + currentTimeoutMs + "ms)...");

        // Line 12: wait for (n-f) PREPARE votes with timeout
        List<MSG> prepareVotes = waitForQuorum(PHASE_PREPARE_VOTE, view, currentTimeoutMs);

        if (prepareVotes.size() < n - f) {
            System.out.println("[LEADER" + id + "] Timeout waiting for PREPARE votes, triggering view change");
            nextView();
            return;
        }

        System.out.println("[LEADER" + id + "] Got PREPARE quorum! Broadcasting PRE-COMMIT");

        // Line 13: prepareQC ← QC(V): combine threshold SigShares into one signature
        byte[] voteContent = MSG.voteContentBytes(PHASE_PREPARE_VOTE, prepareVotes.get(0).getNode(), view);
        List<SigShare> shareList = new ArrayList<>();
        for (MSG v : prepareVotes) {
            try {
                shareList.add(ThresholdCrypto.sigShareFromBytes(v.getPartialSignature()));
            } catch (Exception e) {
                System.err.println("[LEADER" + id + "] Dropping malformed PREPARE_VOTE share from " + v.getFrom() +
                                   ": " + e.getMessage());
            }
        }
        if (shareList.size() < n - f) {
            System.err.println("[LEADER" + id + "] Insufficient valid PREPARE_VOTE shares (" + shareList.size() + "/" +
                               (n - f) + "). Triggering view change.");
            nextView();
            return;
        }
        byte[] combined;
        try {
            combined = ThresholdCrypto.combineFirstValid(voteContent, shareList.toArray(new SigShare[0]),
                                                         Membership.getThresholdGroupKey());
        } catch (Exception e) {
            System.err.println("[LEADER" + id + "] Failed to combine PREPARE_VOTE shares: " + e.getMessage() +
                               ". Triggering view change.");
            nextView();
            return;
        }
        QuorumCertificate qc = new QuorumCertificate(PHASE_PREPARE_VOTE, prepareVotes.get(0).getNode(), view, combined);
        prepareQC = qc;

        // Line 14: broadcast Msg(pre-commit, ⊥, prepareQC)
        MSG msg = new MSG(PHASE_PRECOMMIT, null, prepareQC, view, id);
        broadcast(MSG.serialize(msg), 500);

        // After broadcasting PRE-COMMIT, wait for quorum of PRE-COMMIT votes
        commitPhase();
    }

    /**
     * Line 15-18: Replica handles PRE-COMMIT message
     */
    private void handlePreCommit(MSG msg) throws Exception {
        if (msg == null) return;

        // Line 16: verify message from leader(curView) and matchingQC
        if (!msg.getFrom().equals(currentLeaderId(curRound.get()))) {
            System.err.println("[REPLICA" + id + "] Ignoring PRE-COMMIT from non-leader: " + msg.getFrom());
            return;
        }

        if (!matchingQC(msg.getJustification(), PHASE_PREPARE_VOTE, curRound.get())) {
            System.err.println("[REPLICA" + id + "] PRE-COMMIT QC does not match PREPARE phase");
            return;
        }

        System.out.println("[REPLICA" + id + "] Received PRE-COMMIT from leader " + msg.getFrom());
        isActive = true;

        // Line 17: prepareQC ← m.justify
        prepareQC = msg.getJustification();

        // Line 18: send voteMsg(pre-commit, m.justify.node, ⊥) to leader(curView)
        MSG voteMsg = new MSG(PHASE_PRECOMMIT_VOTE, msg.getJustification().getNode(), null, msg.getViewNumber(), id);

        // Threshold-sign the canonical vote content
        SigShare sigShare = ThresholdCrypto.sign(
            MSG.voteContentBytes(PHASE_PRECOMMIT_VOTE, msg.getJustification().getNode(), msg.getViewNumber()),
            Membership.getThresholdKeyShare(id));
        voteMsg.setPartialSignature(ThresholdCrypto.sigShareToBytes(sigShare));

        sendTo(currentLeaderId(curRound.get()), MSG.serialize(voteMsg), 500);
        updateExpectedLeaderMessage(PHASE_COMMIT, msg.getViewNumber());
    }

    /**
     * Line 19-22: Leader waits for PRE-COMMIT votes with timeout and broadcasts COMMIT
     */
    private void commitPhase() throws Exception {
        if (!isLeader(curRound.get())) return;

        int view = curRound.get();
        System.out.println("[LEADER" + id + "] Waiting for PRE-COMMIT vote quorum for view " + view +
                           " (timeout: " + currentTimeoutMs + "ms)...");

        // Line 20: wait for (n-f) PRE-COMMIT votes with timeout
        List<MSG> precommitVotes = waitForQuorum(PHASE_PRECOMMIT_VOTE, view, currentTimeoutMs);

        if (precommitVotes.size() < n - f) {
            System.out.println("[LEADER" + id + "] Timeout waiting for PRE-COMMIT votes, triggering view change");
            nextView();
            return;
        }

        System.out.println("[LEADER" + id + "] Got PRE-COMMIT quorum! Broadcasting COMMIT");

        // Line 21: precommitQC ← QC(V):  combine threshold SigShares
        byte[] voteContent = MSG.voteContentBytes(PHASE_PRECOMMIT_VOTE, precommitVotes.get(0).getNode(), view);
        List<SigShare> shareList = new ArrayList<>();
        for (MSG v : precommitVotes) {
            try {
                shareList.add(ThresholdCrypto.sigShareFromBytes(v.getPartialSignature()));
            } catch (Exception e) {
                System.err.println("[LEADER" + id + "] Dropping malformed PRECOMMIT_VOTE share from " + v.getFrom() +
                                   ": " + e.getMessage());
            }
        }
        if (shareList.size() < n - f) {
            System.err.println("[LEADER" + id + "] Insufficient valid PRECOMMIT_VOTE shares (" + shareList.size() +
                               "/" + (n - f) + "). Triggering view change.");
            nextView();
            return;
        }
        byte[] combined;
        try {
            combined = ThresholdCrypto.combineFirstValid(voteContent, shareList.toArray(new SigShare[0]),
                                                         Membership.getThresholdGroupKey());
        } catch (Exception e) {
            System.err.println("[LEADER" + id + "] Failed to combine PRECOMMIT_VOTE shares: " + e.getMessage() +
                               ". Triggering view change.");
            nextView();
            return;
        }
        QuorumCertificate qc =
            new QuorumCertificate(PHASE_PRECOMMIT_VOTE, precommitVotes.get(0).getNode(), view, combined);
        precommitQC = qc;

        // Line 22: broadcast Msg(commit, ⊥, precommitQC)
        MSG msg = new MSG(PHASE_COMMIT, null, precommitQC, view, id);
        broadcast(MSG.serialize(msg), 500);

        // After broadcasting COMMIT, wait for quorum of COMMIT votes
        decidePhase();
    }

    /**
     * Line 23-26: Replica handles COMMIT message
     */
    private void handleCommit(MSG msg) throws Exception {
        if (msg == null) return;

        // Line 24: verify message from leader(curView) and matchingQC
        if (!msg.getFrom().equals(currentLeaderId(curRound.get()))) {
            System.err.println("[REPLICA" + id + "] Ignoring COMMIT from non-leader: " + msg.getFrom());
            return;
        }

        if (!matchingQC(msg.getJustification(), PHASE_PRECOMMIT_VOTE, curRound.get())) {
            System.err.println("[REPLICA" + id + "] COMMIT QC does not match PRE-COMMIT phase");
            return;
        }

        System.out.println("[REPLICA" + id + "] Received COMMIT from leader " + msg.getFrom());
        isActive = true;

        // Line 25: lockedQC ← m.justify
        lockedQC = msg.getJustification();

        // Line 26: send voteMsg(commit, m.justify.node, ⊥) to leader(curView)
        MSG voteMsg = new MSG(PHASE_COMMIT_VOTE, msg.getJustification().getNode(), null, msg.getViewNumber(), id);

        // Threshold-sign the canonical vote content
        SigShare sigShare = ThresholdCrypto.sign(
            MSG.voteContentBytes(PHASE_COMMIT_VOTE, msg.getJustification().getNode(), msg.getViewNumber()),
            Membership.getThresholdKeyShare(id));
        voteMsg.setPartialSignature(ThresholdCrypto.sigShareToBytes(sigShare));

        sendTo(currentLeaderId(curRound.get()), MSG.serialize(voteMsg), 500);
        updateExpectedLeaderMessage(PHASE_DECIDE, msg.getViewNumber());
    }

    /**
     * Line 27-30: Leader waits for COMMIT votes with timeout and broadcasts DECIDE
     */
    private void decidePhase() throws Exception {
        if (!isLeader(curRound.get())) return;

        int view = curRound.get();
        System.out.println("[LEADER" + id + "] Waiting for COMMIT vote quorum for view " + view +
                           " (timeout: " + currentTimeoutMs + "ms)...");

        // Line 28: wait for (n-f) COMMIT votes with timeout
        List<MSG> commitVotes = waitForQuorum(PHASE_COMMIT_VOTE, view, currentTimeoutMs);

        if (commitVotes.size() < n - f) {
            System.out.println("[LEADER" + id + "] Timeout waiting for COMMIT votes, triggering view change");
            nextView();
            return;
        }

        System.out.println("[LEADER" + id + "] Got COMMIT quorum! Broadcasting DECIDE");

        // Line 29: commitQC ← QC(V): combine threshold SigShares
        byte[] voteContent = MSG.voteContentBytes(PHASE_COMMIT_VOTE, commitVotes.get(0).getNode(), view);
        List<SigShare> shareList = new ArrayList<>();
        for (MSG v : commitVotes) {
            try {
                shareList.add(ThresholdCrypto.sigShareFromBytes(v.getPartialSignature()));
            } catch (Exception e) {
                System.err.println("[LEADER" + id + "] Dropping malformed COMMIT_VOTE share from " + v.getFrom() +
                                   ": " + e.getMessage());
            }
        }
        if (shareList.size() < n - f) {
            System.err.println("[LEADER" + id + "] Insufficient valid COMMIT_VOTE shares (" + shareList.size() + "/" +
                               (n - f) + "). Triggering view change.");
            nextView();
            return;
        }
        byte[] combined;
        try {
            combined = ThresholdCrypto.combineFirstValid(voteContent, shareList.toArray(new SigShare[0]),
                                                         Membership.getThresholdGroupKey());
        } catch (Exception e) {
            System.err.println("[LEADER" + id + "] Failed to combine COMMIT_VOTE shares: " + e.getMessage() +
                               ". Triggering view change.");
            nextView();
            return;
        }
        QuorumCertificate qc = new QuorumCertificate(PHASE_COMMIT_VOTE, commitVotes.get(0).getNode(), view, combined);
        commitQC = qc;

        // Line 30: broadcast Msg(decide, ⊥, commitQC)
        MSG msg = new MSG(PHASE_DECIDE, null, commitQC, view, id);
        broadcast(MSG.serialize(msg), 500);

        // Execute decide the same way every non-leader replica does
        // Ensures the leader and replicas share a single execution path
        // and that ledger.add / nextViewOnSuccess happen before the loopback
        handleDecide(msg);
    }

    /**
     * Line 31-34: Handles DECIDE message. Unified path for both leader and replicas.
     */
    private void handleDecide(MSG msg) throws Exception {
        // Line 33: verify message from leader(curView) and matchingQC
        if (!msg.getFrom().equals(currentLeaderId(msg.getViewNumber()))) {
            System.err.println("[REPLICA" + id + "] Ignoring DECIDE from non-leader: " + msg.getFrom());
            return;
        }

        if (!matchingQC(msg.getJustification(), PHASE_COMMIT_VOTE, msg.getViewNumber())) {
            System.err.println("[REPLICA" + id + "] DECIDE QC does not match COMMIT phase");
            return;
        }

        // Prevent double-execution if both the call from decidePhase and the loopback UDP
        // message reach here concurrently for the same view
        if (!decidedViews.add(msg.getViewNumber())) {
            System.out.println("[" + id + "] View " + msg.getViewNumber() + " already decided, skipping duplicate.");
            return;
        }

        System.out.println("[" + id + "] Received DECIDE from " + msg.getFrom() + " for proposal " +
                           msg.getJustification().getNode().getId());
        isActive = true;

        String committed = msg.getJustification().getNode().getCommand();
        System.out.println("[" + id + "] Committing command: " + committed);

        // A (valid) DECIDE always advances the HotStuff ledger.
        // Line 34: execute new commands through m.justify.node
        ledger.add(msg.getJustification().getNode());

        JsonObject committedPayload = decodeBlockCommand(committed);
        List<TxResult> results = new ArrayList<>();
        if (committedPayload != null) {
            Block block = extractBlock(committedPayload);
            if (block == null) {
                System.err.println("[" + id + "] Invalid committed block payload");
                return;
            }
            
            results = blockchain.applyCommittedBlock(block);
            
            // Remove committed transactions from local mempool
            mempool.remove(block.getTransactions());

            JsonArray acks = committedPayload.has("acks") ? committedPayload.getAsJsonArray("acks") : null;
            if (acks != null) {
                for (int i = 0; i < acks.size(); i++) {
                    JsonObject ack = acks.get(i).getAsJsonObject();
                    String clientId = ack.has("clientId") ? ack.get("clientId").getAsString() : null;
                    String requestId = ack.has("requestId") ? ack.get("requestId").getAsString() : null;
                    if (clientId != null && requestId != null) {
                        sendClientReply(clientId, requestId, results);
                    }
                }
            }
        } else {
            ClientCommand d = ClientCommand.decodeClientCommand(committed);
            if (d != null) {
                sendClientReply(d.getClientId(), d.getRequestId(), results);
            }
        }
        System.out.println("[" + id + "] Committed proposal to ledger. Ledger size: " + ledger.size());

        // Update highQC and clean stored proposal for this view
        highQC = prepareQC;
        storedProposals.remove(msg.getViewNumber());

        // Finally block (lines 35-36): advance to next view after successful decide
        nextViewOnSuccess();
    }

    /**
     * Reset timeout to minimum when progress is made (decision reached)
     */
    private void resetTimeout() {
        currentTimeoutMs = MIN_TIMEOUT_MS;
        System.out.println("[TIMEOUT] Reset timeout duration to " + MIN_TIMEOUT_MS + "ms");
    }

    /**
     * Advances to the next view after a successful decide.
     * Lines 35-36 Finally block: send Msg(new-view, ⊥, prepareQC) to leader(curView + 1)
     */
    private void nextViewOnSuccess() throws Exception {
        int oldView = curRound.get();
        curRound.incrementAndGet();
        int newView = curRound.get();

        cleanupView(oldView, true);

        // Reset timeout on a successful completion
        resetTimeout();
        System.out.println("[VIEW-CHANGE" + id + "] Successful decide, advancing from view " + oldView + " to view " +
                           newView);

        // In the new view replicas wait for PREPARE from the new leader
        updateExpectedLeaderMessage(PHASE_PREPARE, newView);

        // Line 36: send Msg(new-view, ⊥, prepareQC) to leader(curView + 1)
        sendNewViewMessage();
    }

    /**
     * Line 35-36: nextView interrupt handler with exponential backoff
     */
    private void nextView() throws Exception {
        if (!running) {
            return;
        }
        synchronized (curRound) {
            int oldView = curRound.get();
            curRound.incrementAndGet();
            int newView = curRound.get();

            cleanupView(oldView, false);

            // Increment the interrupt token to invalidate ongoing operations
            interruptToken.incrementAndGet();

            // Double the timeout duration (exponential backoff)
            currentTimeoutMs = Math.min(currentTimeoutMs * 2, MAX_TIMEOUT_MS);
            System.out.println("[VIEW-CHANGE" + id + "] Moving from view " + oldView + " to view " + newView +
                               ". Next timeout duration: " + currentTimeoutMs + "ms");

            // In a new view, replicas wait for the PREPARE message from the new leader
            updateExpectedLeaderMessage(PHASE_PREPARE, newView);

            // Send NEW_VIEW message to leader of next view
            sendNewViewMessage();
        }
    }

    /**
     * Removes all per-view state accumulated during view.
     * Called at the start of every view transition (both success and timeout).
     */
    private void cleanupView(int view, boolean committed) {
        messages.keySet().removeIf(k -> k.contains("_" + view));
        newViewVotes.remove(view);
        activeLeaderViews.remove(view);
        // Only discard the stored proposal when the value was committed. On a timeout the proposal
        // must be preserved so that the next leader can repropose it via the NEW_VIEW handler.
        if (committed) {
            storedProposals.remove(view);
        }
        // decidedViews is not cleared (UDP loopback DECIDE packet can arrive after
        // nextViewOnSuccess() advances curRound past V) so we need to drop it
        System.out.println("[VIEW-CHANGE" + id + "] Cleaned up state for view " + view);
    }

    /**
     * Line 36: send Msg(new-view, ⊥, prepareQC) to leader(curView + 1)
     */
    private void sendNewViewMessage() throws Exception {
        int targetView = curRound.get();
        QuorumCertificate justify = prepareQC != null ? prepareQC : new QuorumCertificate(null);

        MSG newViewMsg = new MSG(PHASE_NEW_VIEW, null, justify, targetView - 1, id);
        String leaderOfNextView = currentLeaderId(targetView);

        System.out.println("[REPLICA" + id + "] Sending NEW_VIEW(view=" + (targetView - 1) + ") to leader " +
                           leaderOfNextView);
        sendTo(leaderOfNextView, MSG.serialize(newViewMsg), 500);

        // Ensure the leader sends a NEW_VIEW message to itself
        if (id.equals(leaderOfNextView)) {
            System.out.println("[LEADER" + id + "] Sending NEW_VIEW to itself for view " + targetView);
            onReceive(MSG.serialize(newViewMsg));
        }
    }

    // Send NEW_VIEW message to leader of view 0
    private void initViewZero() {
        try {
            String leaderId = currentLeaderId(0);

            QuorumCertificate emptyQC = new QuorumCertificate(null); // Empty QC for the first view
            MSG newViewMsg = new MSG(PHASE_NEW_VIEW, null, emptyQC, 0 - 1, id);

            System.out.println("[REPLICA" + id + "] Sending NEW_VIEW to leader of view 0: " + leaderId);
            sendTo(leaderId, MSG.serialize(newViewMsg), 500);
        } catch (Exception e) {
            System.err.println("[REPLICA" + id + "] Failed to send NEW_VIEW on boot: " + e.getMessage());
        }

        if (isLeader(0)) {
            System.out.println("[LEADER" + id + "] I am the leader for view 0, sending NEW_VIEW to myself");
            
            // Wait for f + 1 NEW_VIEW messages
            List<MSG> newViewMessages = waitForQuorum(PHASE_NEW_VIEW, 0, currentTimeoutMs);

            if (newViewMessages.size() < n - f) {
                System.out.println("[LEADER" + id + "] Timeout waiting for f + 1 NEW_VIEW messages. Aborting.");
                return;
            }

            System.out.println("[LEADER" + id + "] Received f + 1 NEW_VIEW messages. Ready to start view 0.");
        }
    }

    // Select the highest QC from NEW_VIEW votes to become the new highQC
    private void selectHighQCFromNewView(int targetView, Set<MSG> newViewVotes) {
        QuorumCertificate bestQC = null;
        int bestViewNum = -1;

        for (MSG vote : newViewVotes) {
            QuorumCertificate qc = vote.getJustification();
            if (qc != null && (bestQC == null || qc.getViewNumber() > bestViewNum)) {
                bestQC = qc;
                bestViewNum = qc.getViewNumber();
            }
        }

        if (bestQC != null) {
            highQC = bestQC;
            System.out.println("[LEADER" + id + "] Selected highQC from NEW_VIEW votes for view " + targetView +
                               " with viewNumber: " + bestQC.getViewNumber());
        } else {
            // Fallback to empty QC if no valid QCs found
            highQC = new QuorumCertificate(null);
            System.out.println("[LEADER" + id + "] No valid QCs in NEW_VIEW votes, using empty highQC");
        }
    }

    // Handles incoming messages and routes them by type and view.
    public void onReceive(byte[] data) throws Exception {
        if (!running) {
            return;
        }

        MSG msg = MSG.deserialize(data);
        String typ = msg.getType();

        System.out.println("[" + id + "] Received message with type " + typ + " from " + msg.getFrom() + " for view " +
                           msg.getViewNumber());

        synchronized (curRound) {
            // Catch up to higher views if a valid leader message arrives
            if (msg.getViewNumber() > curRound.get()) {
                System.out.println("[REPLICA" + id + "] Catching up to higher view " + msg.getViewNumber());
                curRound.set(msg.getViewNumber());
                resetTimeout();  // Reset timeout for the new view
            }

            switch (typ) {
                case PHASE_PREPARE:
                    if (matchingMsg(msg, PHASE_PREPARE, curRound.get())) {
                        storeMessage(msg);
                        handlePrepare(msg);
                    } else {
                        System.out.println("[REPLICA" + id + "] Ignoring PREPARE for view " + msg.getViewNumber() +
                                           " (current view: " + curRound.get() + ")");
                    }
                    break;
                case PHASE_PREPARE_VOTE:
                    if (matchingMsg(msg, PHASE_PREPARE_VOTE, curRound.get())) {
                        storeMessage(msg);
                    }
                    break;
                case PHASE_PRECOMMIT:
                    if (matchingMsg(msg, PHASE_PRECOMMIT, curRound.get())) {
                        storeMessage(msg);
                        handlePreCommit(msg);
                    }
                    break;
                case PHASE_PRECOMMIT_VOTE:
                    if (matchingMsg(msg, PHASE_PRECOMMIT_VOTE, curRound.get())) {
                        storeMessage(msg);
                    }
                    break;
                case PHASE_COMMIT:
                    if (matchingMsg(msg, PHASE_COMMIT, curRound.get())) {
                        storeMessage(msg);
                        handleCommit(msg);
                    }
                    break;
                case PHASE_COMMIT_VOTE:
                    if (matchingMsg(msg, PHASE_COMMIT_VOTE, curRound.get())) {
                        storeMessage(msg);
                    }
                    break;
                case PHASE_DECIDE:
                    if (matchingMsg(msg, PHASE_DECIDE, curRound.get())) {
                        storeMessage(msg);
                        handleDecide(msg);
                    }
                    break;
                case PHASE_NEW_VIEW:
                    if (matchingMsg(msg, PHASE_NEW_VIEW, msg.getViewNumber())) { 
                        if (isLeader(msg.getViewNumber() + 1)) {
                            storeMessage(msg);
                            // Store NEW_VIEW message to collect QCs for highQC selection
                            int targetView = msg.getViewNumber() + 1;
                            newViewVotes.computeIfAbsent(targetView, k -> ConcurrentHashMap.newKeySet()).add(msg);

                            if (targetView == curRound.get()) {
                                // Check if we have quorum of NEW_VIEW messages
                                Set<MSG> votes = newViewVotes.getOrDefault(targetView, new HashSet<>());
                                if (votes.size() >= n - f) {
                                    if (!activeLeaderViews.add(targetView)) {
                                        break;
                                    }
                                    try {
                                        // Select highQC from the NEW_VIEW quorum
                                        selectHighQCFromNewView(targetView, votes);
                                        // Repropose the uncommitted command from the timed-out view (if any).
                                        String reproposal = storedProposals.get(msg.getViewNumber());
                                        if (reproposal != null) {
                                            preparePhase(reproposal, 5000);
                                        }
                                        clearOldProposals(targetView);
                                    } catch (Exception e) {
                                        System.out.println("[LEADER" + id +
                                                           "] Error during prepare phase: " + e.getMessage());
                                    }
                                } else {
                                    System.out.println("[LEADER" + id +
                                                       "] Waiting for quorum of NEW_VIEW messages. Have " +
                                                       votes.size() + "/" + (n - f));
                                }
                            } else {
                                System.out.println("[LEADER" + id + "] Queued NEW_VIEW for view " + targetView);
                            }
                        }
                    } else {
                        System.out.println("[REPLICA" + id + "] Ignoring NEW_VIEW for view " + msg.getViewNumber() +
                                           " (current view: " + curRound.get() + ")");
                    }
                    break;
                default:
                    System.out.println("Unknown message type: " + typ);
                    break;
            }
        }
    }


    // Stores a message in the message map.
    private void storeMessage(MSG msg) {
        synchronized (messages) { messages.put(msg.getFrom() + "_" + msg.getType() + "_" + msg.getViewNumber(), msg); }
    }

    // Check if a proposal is safe to vote for, based on the lockedQC.
    private boolean safeNode(Node node, QuorumCertificate qc) {
        if (node == null) {
            System.err.println("[DEBUG" + id + "] safeNode: node is null. Rejecting.");
            return false;
        }
        if (lockedQC == null || lockedQC.getNode() == null) {
            System.out.println("[DEBUG" + id + "] safeNode: No lockedQC or lockedQC.node is null. Node is safe.");
            return true;
        }

        // Check if node extends from (is descendant of) lockedQC.node
        if (extendsFrom(node, lockedQC.getNode())) {
            System.out.println("[DEBUG" + id + "] safeNode: Node extends from lockedQC.node. Node is safe.");
            return true;
        }

        // Or if the QC has a higher view number than lockedQC
        boolean isSafe = qc != null && qc.getViewNumber() > lockedQC.getViewNumber();
        System.out.println("[DEBUG" + id + "] safeNode: Node is " + (isSafe ? "safe" : "unsafe") + ". lockedQC.view=" +
                           lockedQC.getViewNumber() + ", qc.view=" + (qc != null ? qc.getViewNumber() : "null"));
        return isSafe;
    }

    // Check if node extends from (is a descendant of) ancestor.
    private boolean extendsFrom(Node node, Node ancestor) {
        if (node == null) return false;
        if (ancestor == null) return true;

        Node current = node;
        // TODO hardcoded limit isn't a viable future solution
        for (int depth = 0; depth < 100 && current != null; depth++) {
            if (current.equals(ancestor)) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }

    // Checks if a message matches the expected type and view number.
    private boolean matchingMsg(MSG msg, String type, int viewNumber) {
        return msg.getType().equals(type) && msg.getViewNumber() == viewNumber;
    }

    // Checks if a QC matches, expected type, view number and combined threshold signature
    private boolean matchingQC(QuorumCertificate qc, String type, int viewNumber) {
        if (qc == null || qc.getNode() == null) return false;
        if (qc.getViewNumber() != viewNumber || !qc.getType().equals(type)) return false;

        try {
            byte[] voteContent = MSG.voteContentBytes(qc.getType(), qc.getNode(), qc.getViewNumber());
            return ThresholdCrypto.verify(voteContent, qc.getCombinedSignature(), Membership.getThresholdGroupKey());
        } catch (Exception e) {
            System.err.println("[REPLICA" + id + "] QC signature verification failed: " + e.getMessage());
            return false;
        }
    }

    // Wait for quorum with timeout support for exponential backoff.
    private List<MSG> waitForQuorum(String type, int viewNumber, long timeoutMs) {
        List<MSG> quorumMessages = Collections.synchronizedList(new ArrayList<>());
        long startTime = System.currentTimeMillis();
        int currentToken = interruptToken.get();

        System.out.println("[QUORUM" + id + "] Waiting for " + type + " quorum (view=" + viewNumber +
                           ", timeout=" + timeoutMs + "ms, need " + (n - f) + " messages)");

        while (System.currentTimeMillis() - startTime < timeoutMs) {
            synchronized (messages) {
                for (MSG msg : messages.values()) {
                    if (matchingMsg(msg, type, viewNumber) && !quorumMessages.contains(msg)) {
                        quorumMessages.add(msg);
                        System.out.println("[QUORUM" + id + "] Collected " + quorumMessages.size() + "/" + (n - f) +
                                           " messages for " + type);

                        if (quorumMessages.size() >= n - f) {
                            System.out.println("[QUORUM" + id + "] Quorum reached for " + type);
                            // Return any additional messages already buffered so the
                            // leader has extra candidates if one partial signature turns out invalid.
                            for (MSG extra : messages.values()) {
                                if (matchingMsg(extra, type, viewNumber) && !quorumMessages.contains(extra)) {
                                    quorumMessages.add(extra);
                                }
                            }
                            return quorumMessages;
                        }
                    }
                }
            }

            // Abort if the interrupt token has changed
            if (interruptToken.get() != currentToken) {
                System.out.println("[QUORUM" + id + "] Aborting quorum wait due to view change");
                return quorumMessages;
            }

            try {
                Thread.sleep(10);  // Avoid busy wait
            } catch (InterruptedException e) {
                System.out.println("[QUORUM" + id + "] Interrupted while waiting for " + type);
                return quorumMessages;
            }
        }

        // Returns collected messages even if quorum not reached in timeout case
        System.out.println("[TIMEOUT" + id + "] Timeout while waiting for " + type + " quorum for view " + viewNumber +
                           " (collected " + quorumMessages.size() + "/" + (n - f) + ")");
        return quorumMessages;
    }

    // Checks if a leader message of the expected type and view number exists
    private boolean hasLeaderMessage(String type, int viewNumber) {
        String expectedLeader = currentLeaderId(viewNumber);
        synchronized (messages) {
            for (MSG msg : messages.values()) {
                if (matchingMsg(msg, type, viewNumber) && expectedLeader.equals(msg.getFrom())) {
                    return true;
                }
            }
        }
        return false;
    }

    // Broadcasts a message to all members of the replica group
    private void broadcast(byte[] msg, int timeoutMs) throws Exception {
        MSG deserializedMsg = MSG.deserialize(msg);
        System.out.println("\n[LEADER" + id + "]Broadcasting to all members: \n" + deserializedMsg);
        for (String m : members) {
            if (id.equals(m)) {
                sendTo(m, msg, timeoutMs);
                continue;
            }

            // Do not let an offline replica block leader progress between phases.
            Thread senderThread = new Thread(() -> {
                try {
                    sendTo(m, msg, timeoutMs);
                } catch (Exception e) {
                    System.err.println("[LEADER" + id + "] Failed sending " + deserializedMsg.getType() + " to " + m +
                                       ": " + e.getMessage());
                }
            }, "broadcast-" + id + "-" + deserializedMsg.getType() + "-" + m);
            senderThread.setDaemon(true);
            senderThread.start();
        }
    }

    // Sends a message to a specific replica
    private void sendTo(String destId, byte[] data, int timeoutMs) throws Exception {
        if (!running) {
            return;
        }

        String host = hosts.get(destId);
        Integer port = ports.get(destId);
        if (host == null || port == null) return;

        // Attempt to determine the type of the serialized object for logging
        try {
            Object deserializedObj = CryptoUtils.deserialize(data, data.length);
            if (deserializedObj instanceof MSG) {
                System.out.println("\n(sendTo" + id + "] Sending MSG to " + destId + ": " + deserializedObj);
            } else if (deserializedObj instanceof ClientCommand) {
                System.out.println("\n(sendTo" + id + "] Sending ClientCommand to " + destId + ": " + deserializedObj);
            } else {
                System.out.println("\n(sendTo" + id + "] Sending unknown object to " + destId);
            }
        } catch (Exception e) {
            System.out.println("\n(sendTo" + id + "] Unable to determine object type for logging.");
        }

        // Send the data using APL
        AuthenticatedPerfectLink.sendWithAck(host, port, data, id, privKey, timeoutMs);
    }

    // Sends a message to a specific client
    private void sendToClient(String clientId, byte[] data, int timeoutMs) throws Exception {
        if (!running) {
            return;
        }

        String host = clientHosts.get(clientId);
        Integer port = clientPorts.get(clientId);
        if (host == null || port == null) return;

        System.out.println("\n(sendToClient" + id + "] Sending data to client " + clientId);
        AuthenticatedPerfectLink.sendWithAck(host, port, data, id, privKey, timeoutMs);
    }

    // Handles a client request by verifying and queuing it for processing
    public void onClientRequest(ClientRequest req) throws Exception {
        if (!running) {
            return;
        }

        if (req == null) return;

        // verify client signature
        if (!verifyClientRequest(req)) {
            System.err.println("[REPLICA" + id + "] Invalid client request signature from " + req.getClientId());
            return;
        }

        // Dedup
        if (!seenClientRequests.add(req.getRequestId())) {
            return;
        }

        if (isNonceQueryCommand(req.getCommand())) {
            String queriedAddress = decodeNonceQueryAddress(req.getCommand());
            if (queriedAddress == null || queriedAddress.isEmpty()) {
                sendClientReply(req.getClientId(), req.getRequestId(), false, null, Transaction.REVERT);
                return;
            }

            long chainNonce = blockchain.getAccountNonce(queriedAddress);
            sendClientReply(req.getClientId(), req.getRequestId(), true, Long.toString(chainNonce), Transaction.RETURN);
            return;
        }

        Transaction parsedTx = parseTransactionCommand(req.getCommand());
        if (parsedTx != null) {
            // Add to local mempool instead of blockchain
            mempool.add(parsedTx);
            System.out.println("[REPLICA" + id + "] Added tx to mempool: " + parsedTx.getFrom() + " -> " +
                               parsedTx.getTo() + " : " + parsedTx.getValue());
        }

        requestQueue.offer(req);
        System.out.println("Queued client request: " + req.getRequestId());
    }

    private boolean isNonceQueryCommand(String command) {
        return command != null && command.startsWith(NONCE_QUERY_PREFIX);
    }

    private String decodeNonceQueryAddress(String command) {
        if (!isNonceQueryCommand(command)) {
            return null;
        }
        return command.substring(NONCE_QUERY_PREFIX.length()).trim();
    }

    // Verifies the signature of a client request
    public boolean verifyClientRequest(ClientRequest req) {
        try {
            PublicKey clientPk = Membership.getPublicKey(req.getClientId());
            if (clientPk == null || req.getSignature() == null) return false;

            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(clientPk);
            verifier.update(req.signingBytes());
            return verifier.verify(req.getSignature());
        } catch (Exception e) {
            return false;
        }
    }

    // Notifies client about the execution of their request
    private void sendClientReply(String clientId, String requestId, List<TxResult> results) {
        try {
            for (TxResult res : results) {
                System.out.println("Notifying client " + clientId + " about execution of request " + requestId);
                ClientReply rep = new ClientReply(id, requestId, curRound.get(), res);
                byte[] sig = CryptoUtils.sign(rep.signingBytes(), privKey);
                rep.setSignature(sig);
                sendToClient(clientId, CryptoUtils.serializeObject(rep), 500);
            }
        } catch (Exception e) {
            System.err.println("[REPLICA" + id + "] Failed sending client reply: " + e.getMessage());
        }
    }

    private void sendClientReply(String clientId, String requestId, boolean executed, String returnData, String opcode) {
        try {
            ClientReply rep = new ClientReply(id, requestId, curRound.get(), executed, returnData, opcode);
            byte[] sig = CryptoUtils.sign(rep.signingBytes(), privKey);
            rep.setSignature(sig);
            sendToClient(clientId, CryptoUtils.serializeObject(rep), 500);
        } catch (Exception e) {
            System.err.println("[REPLICA" + id + "] Failed sending query reply: " + e.getMessage());
        }
    }

    // Starts a thread that processes commands from the queue sequentially.
    private void startCommandProcessor() {
        commandProcessorThread = new Thread(() -> {
            System.out.println("[PROCESSOR" + id + "] Command processor started");
            while (running) {
                try {
                    // blocks until a command is available
                    ClientRequest req = requestQueue.take();

                    System.out.println("[PROCESSOR" + id + "] Processing request: " + req.getRequestId());

                    // Only leader proposes; non-leaders await consensus
                    if (!isLeader(curRound.get())) {
                        System.out.println("[PROCESSOR" + id + "] Not leader for current view, skipping proposal");
                        continue;
                    }

                    List<ClientRequest> batch =
                        collectLeaderBatch(req, LEADER_MAX_BATCH_REQUESTS, LEADER_BLOCK_TIMEOUT_MS);
                    List<ClientRequest> acceptedRequests = new ArrayList<>();
                    for (ClientRequest request : batch) {
                        if (parseTransactionCommand(request.getCommand()) != null) {
                            acceptedRequests.add(request);
                        }
                    }

                    if (acceptedRequests.isEmpty()) {
                        continue;
                    }

                    // Build block from local mempool
                    Block candidateBlock = buildBlockFromMempool();
                    if (candidateBlock == null) {
                        continue;
                    }

                    String encodedCommand = encodeBlockCommand(candidateBlock, acceptedRequests);

                    // blocks until the full consensus round completes
                    preparePhase(encodedCommand, 5000);

                    System.out.println("[PROCESSOR" + id + "] Consensus completed for block " +
                                       candidateBlock.getNumber());
                } catch (InterruptedException e) {
                    if (running) {
                        System.out.println("[PROCESSOR" + id + "] Interrupted: " + e.getMessage());
                    }
                    break;
                } catch (Exception e) {
                    if (running) {
                        System.err.println("[PROCESSOR" + id + "] Error processing request: " + e.getMessage());
                        e.printStackTrace();
                    }
                }
            }
        }, "CommandProcessor-" + id);
        commandProcessorThread.setDaemon(true);
        commandProcessorThread.start();
    }

    // Replica-side timeout monitor for leader messages.
    private void startReplicaPhaseTimeoutMonitor() {
        replicaPhaseTimeoutMonitorThread = new Thread(() -> {
            System.out.println("[REPLICA-TIMEOUT" + id + "] Replica phase timeout monitor started");
            while (running) {
                try {
                    if (isLeader(curRound.get()) || !isActive) {
                        Thread.sleep(100);
                        continue;
                    }

                    int viewSnapshot = curRound.get();
                    String expectedTypeSnapshot = expectedLeaderMessageType;
                    long waitStartedAtSnapshot = expectedLeaderMessageSinceMs;
                    int expectedViewSnapshot = expectedLeaderMessageView;

                    // goto nextView interrupt if timeout occurs during wait in any phase.
                    if (expectedViewSnapshot == viewSnapshot && !hasLeaderMessage(expectedTypeSnapshot, viewSnapshot) &&
                        System.currentTimeMillis() - waitStartedAtSnapshot >= currentTimeoutMs &&
                        !isLeader(curRound.get()) && curRound.get() == viewSnapshot &&
                        expectedLeaderMessageView == expectedViewSnapshot &&
                        expectedLeaderMessageType.equals(expectedTypeSnapshot) &&
                        expectedLeaderMessageSinceMs == waitStartedAtSnapshot) {
                        System.out.println("[TIMEOUT" + id + "] Replica timeout while waiting for leader message " +
                                           expectedTypeSnapshot + " in view " + viewSnapshot);
                        System.out.println("[REPLICA-TIMEOUT" + id +
                                           "] Triggering nextView due to timeout waiting for " +
                                           expectedTypeSnapshot + " in view " + viewSnapshot);
                        nextView();
                    }

                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    if (running) {
                        System.out.println("[REPLICA-TIMEOUT" + id + "] Interrupted: " + e.getMessage());
                    }
                    break;
                } catch (Exception e) {
                    if (running) {
                        System.err.println("[REPLICA-TIMEOUT" + id + "] Error: " + e.getMessage());
                    }
                }
            }
        }, "ReplicaPhaseTimeoutMonitor-" + id);
        replicaPhaseTimeoutMonitorThread.setDaemon(true);
        replicaPhaseTimeoutMonitorThread.start();
    }

    // Clears proposals for views older than the current view
    private void clearOldProposals(int currentView) {
        storedProposals.keySet().removeIf(view -> view < currentView - 1);
        System.out.println("[REPLICA" + id + "] Cleared proposals for views older than " + (currentView - 1));
    }

    private List<ClientRequest> collectLeaderBatch(ClientRequest first,
                                                   int maxBlockSize,
                                                   long blockTimeoutMs) throws InterruptedException {
        List<ClientRequest> batch = new ArrayList<>();
        batch.add(first);

        long deadline = System.currentTimeMillis() + blockTimeoutMs;
        while (batch.size() < maxBlockSize) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                break;
            }

            ClientRequest next = requestQueue.poll(remaining, TimeUnit.MILLISECONDS);
            if (next == null) {
                break;
            }
            batch.add(next);
        }

        return batch;
    }

    private Transaction parseTransactionCommand(String command) {
        try {
            return ClientRequest.decodeTransaction(command);
        } catch (Exception e) {
            System.err.println("[HotStuffImpl] Failed to parse transaction command: " + e.getMessage());
            return null;
        }
    }

    // Build a block from the local mempool, selecting txs by gas price under block gas limit.
    private synchronized Block buildBlockFromMempool() {
        if (mempool.size() == 0) {
            System.out.println("[LEADER" + id + "] Mempool empty, cannot build block");
            return null;
        }

        // Get block number and hash from blockchain state
        List<Block> chain = blockchain.getChain();
        long blockNumber = blockchain.getBlockNumber(); // TODO , used to be long blockNumber = chain.size();
        String previousHash = blockchain.getPreviousHash();
        System.out.println("[buildBlockFromMempool] Current chain tip: blockNumber=" + blockNumber + ", previousHash=" +
                           previousHash);
        
        // Get pending transactions
        List<Transaction> candidates = mempool.getPending();

        // Sort transactions deterministically using the same comparator as isLeaderProposalValid
        candidates.sort(this::deterministicTxComparator);
        System.out.println("[buildBlockFromMempool] candidates: " + candidates);

        // Select valid transactions while enforcing per-sender nonce order and block gas cap
        Map<String, Long> expectedNonces = new HashMap<>();
        List<Transaction> selected = new ArrayList<>();
        long selectedGasLimit = 0L; // TODO

        for (Transaction tx : candidates) {
            long expectedNonce = expectedNonces.computeIfAbsent(tx.getFrom(), blockchain::getAccountNonce);
            if (tx.getNonce() != expectedNonce) {
                System.out.println("[buildBlockFromMempool] Invalid nonce for tx from " + tx.getFrom() + " nonce: " + tx.getNonce() + ", expected: " + expectedNonce);
                continue;
            }

            long txGasLimit = tx.getGasLimit();
            if (selectedGasLimit + txGasLimit > LEADER_MAX_BLOCK_GAS_LIMIT) {
                System.out.println("[buildBlockFromMempool] Skipping tx from " + tx.getFrom() + " due to gas limit");
                continue;
            }

            if (blockchain.isTransactionValidByState(tx, false)) {
                selected.add(tx);
                selectedGasLimit += txGasLimit;
                expectedNonces.put(tx.getFrom(), expectedNonce + 1);
                System.out.println("[buildBlockFromMempool] Selected tx from " + tx.getFrom() + " with nonce " + tx.getNonce() +
                               " and gas price " + tx.getGasPrice());
            }
        }

        if (selected.isEmpty()) {
            System.out.println("[LEADER" + id + "] No valid txs in mempool for block");
            return null;
        }

        // Create block
        String blockHash = String.valueOf((blockNumber + previousHash + selected.toString()).hashCode());
        String coinbase = Membership.getCanonicalAddress(id);
        Block block = new Block(blockNumber, blockHash, previousHash, selected, coinbase);
        System.out.println("[LEADER" + id + "] Built block " + blockNumber + " with " + selected.size() +
                       " txs from mempool (gasLimit=" + selectedGasLimit + "/" +
                       LEADER_MAX_BLOCK_GAS_LIMIT + ") with coinbase: " + coinbase);
        return block;
    }

    // Deterministic transaction comparator
    private int deterministicTxComparator(Transaction tx1, Transaction tx2) {
        // Primary: Ascending nonce
        int nonceComparison = Long.compare(tx1.getNonce(), tx2.getNonce());
        if (nonceComparison != 0) return nonceComparison;

        // Secondary: Descending gas price
        int gasPriceComparison = Long.compare(tx2.getGasLimit(), tx1.getGasLimit()); // TODO (deveria ser gasused)
        if (gasPriceComparison != 0) return gasPriceComparison;

        // Tertiary: Lexicographical order of 'from' address
        return tx1.getFrom().compareTo(tx2.getFrom());
    }

    protected String encodeBlockCommand(Block block, List<ClientRequest> requests) {
        JsonObject payload = new JsonObject();
        payload.add("block", gson.toJsonTree(block));

        JsonArray acks = new JsonArray();
        for (ClientRequest req : requests) {
            JsonObject ack = new JsonObject();
            ack.addProperty("clientId", req.getClientId());
            ack.addProperty("requestId", req.getRequestId());
            acks.add(ack);
        }
        payload.add("acks", acks);

        String json = gson.toJson(payload);
        String b64 = Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        return BLOCK_CMD_PREFIX + b64;
    }

    protected JsonObject decodeBlockCommand(String encoded) {
        try {
            if (encoded == null || !encoded.startsWith(BLOCK_CMD_PREFIX)) {
                return null;
            }
            String b64 = encoded.substring(BLOCK_CMD_PREFIX.length());
            String json = new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
            return gson.fromJson(json, JsonObject.class);
        } catch (Exception e) {
            return null;
        }
    }

    protected Block extractBlock(JsonObject payload) {
        try {
            if (payload == null || !payload.has("block")) {
                System.err.println("[extractBlock] Block command payload missing 'block' field");
                return null;
            }
            return gson.fromJson(payload.get("block"), Block.class);
        } catch (Exception e) {
            System.err.println("[extractBlock] Error occurred while extracting block: " + e.getMessage());
            return null;
        }
    }

    protected boolean isLeaderProposalValid(Block block) {
        if (block == null || block.getTransactions() == null || block.getTransactions().isEmpty()) {
            System.out.println("[REPLICA" + id + "] Block is empty");
            return false;
        }

        // Verify coinbase address matches the leader's address
        String expectedCoinbase = Membership.getCanonicalAddress(currentLeaderId(curRound.get()));
        if (!block.getCoinbase().equals(expectedCoinbase)) {
            System.err.println("[REPLICA" + id + "] Invalid coinbase address: " + block.getCoinbase() +
                            ", expected: " + expectedCoinbase);
            return false;
        }

        // This ensures all replicas validate identically
        Map<String, Long> tempNonces = new HashMap<>();
        List<Transaction> transactions = block.getTransactions();

        // Reorder transactions deterministically
        List<Transaction> reorderedTransactions = new ArrayList<>(transactions);
        reorderedTransactions.sort(this::deterministicTxComparator);

        // Check if the leader's order matches the deterministic order
        if (!transactions.equals(reorderedTransactions)) {
            System.err.println("[REPLICA" + id + "] Leader proposed invalid transaction order");
            return false;
        }

        for (Transaction candidate : block.getTransactions()) {

            // This is replicated identically on all nodes
            if (!blockchain.isTransactionValidByState(candidate, false)) {
                System.err.println("[REPLICA" + id + "] Leader proposed invalid transaction: " + candidate.getFrom());
                return false;
            }

            // ALREADY validated above, but we still simulate nonce progression for fee ordering check
            // (This ensures all replicas check fees in the same simulated state)
            long expectedNonce = tempNonces.computeIfAbsent(candidate.getFrom(), 
                key -> blockchain.getAccountNonce(key));
            
            if (candidate.getNonce() != expectedNonce) {
                System.err.println("[REPLICA" + id + "] Nonce mismatch in block for " + candidate.getFrom() + 
                                   ": expected " + expectedNonce + ", got " + candidate.getNonce());
                return false;
            }

            // Advance nonce for this sender
            tempNonces.put(candidate.getFrom(), expectedNonce + 1);
        }

        return true;
    }

    // Shuts down the replica by stopping all background threads and clearing state.
    public void shutdown() {
        running = false;
        isActive = false;
        requestQueue.clear();

        if (commandProcessorThread != null) {
            commandProcessorThread.interrupt();
        }
        if (replicaPhaseTimeoutMonitorThread != null) {
            replicaPhaseTimeoutMonitorThread.interrupt();
        }
    }
}