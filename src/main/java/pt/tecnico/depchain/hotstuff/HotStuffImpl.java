package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.network.AuthenticatedPerfectLink;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.nio.charset.StandardCharsets;

// TODO do a wait until received quorum of votes instead of just counting them in collectVote, to avoid busy waiting
// Tirar timeoutms

/*
  - leader rotation round-robin
  - propose -> replicas send VOTE to leader
  - leader collects quorum (2f+1) -> broadcasts DECIDE
  - each node appends decided Proposal to ledger
*/
public class HotStuffImpl {

    private final List<Node> ledger = Collections.synchronizedList(new ArrayList<>()); // Stores all committed proposals in order
    private final Map<String, Set<MSG>> votes = new ConcurrentHashMap<>();
    private final Map<String, MSG> messages = new ConcurrentHashMap<>();
    private final Map<String, Node> blocksById = new ConcurrentHashMap<>(); // helper to fetch a block by id 
    private final AtomicInteger curRound = new AtomicInteger(0);
    private final AtomicLong lockRound = new AtomicLong(0L); // lock round per replica
    private final String id;
    private final PrivateKey privKey;
    private final KeyPair keyPair;
    private final List<String> members;
    private final Map<String, String> hosts;
    private final Map<String, Integer> ports;
    private final int n;
    private final int f;

    public HotStuffImpl(String id, KeyPair keyPair) {
        this.id = id;
        this.privKey = keyPair.getPrivate();
        this.keyPair = keyPair;

        // load members from Membership
        this.members = new ArrayList<>(Membership.getMembersPorts().keySet());
        Collections.sort(this.members); // deterministic order
        this.ports = Membership.getMembersPorts();
        this.hosts = Membership.getMembersHosts();
        this.n = members.size();
        this.f = (n - 1) / 3;
    }

    /*
     * temp
     */
    public String getId() {
        return id;
    }

    public PrivateKey getPrivateKey() {
        return privKey;
    }

    public boolean isLeader() {
        return id.equals(currentLeaderId());
    }

    public int currentLeaderIndex() {
        return curRound.get() % n;
    }

    public String currentLeaderId() {
        return members.get(currentLeaderIndex());
    }

    // Add phase constants
    private static final String PHASE_PREPARE = "PREPARE";
    private static final String PHASE_PRECOMMIT = "PRECOMMIT";
    private static final String PHASE_COMMIT = "COMMIT";
    private static final String PHASE_DECIDE = "DECIDE";
    private static final String PHASE_PREPARE_VOTE = "PREPARE_VOTE";
    private static final String PHASE_PRECOMMIT_VOTE = "PRECOMMIT_VOTE";
    private static final String PHASE_COMMIT_VOTE = "COMMIT_VOTE";
    private static final String PHASE_NEW_VIEW = "NEW_VIEW";

    // Store QCs for each phase
    private QuorumCertificate prepareQC;
    private QuorumCertificate precommitQC;
    private QuorumCertificate commitQC;
    private QuorumCertificate highQC;

    // Store locked QC
    private QuorumCertificate lockedQC = null;

    /**
     * Propose a new command (only leader)
     * 1. Select highQC (highest prepareQC known)
     * 2. CREATELEAF (Set parent to highQC.node if exists, else root)
     * 3. Create MSG(PREPARE, curProposal, highQC)
     * 4. Broadcast message to replicas
     */
    public void preparePhase(Set<QuorumCertificate> prepareQCs, String command, int timeoutMs) throws Exception {
        if (!isLeader()) return; 

        System.out.println("[LEADER] Proposing command: " + command);

        if (prepareQCs == null) {
            prepareQCs = new HashSet<>(); // Initialize as an empty set
        }

        // For view 0, skip waiting for new-view messages
        if (curRound.get() > 0) {
            System.out.println("[LEADER] Waiting for new-view messages...");
            List<MSG> newViewMessages = waitForQuorum(PHASE_NEW_VIEW, curRound.get() - 1);

            // Select the highest QC from the new-view messages
            highQC = newViewMessages.stream()
                    .map(MSG::getJustification)
                    .max(Comparator.comparingInt(QuorumCertificate::getViewNumber))
                    .orElse(null);
        } else {
            highQC = new QuorumCertificate(null); // Initialize with an empty QC for view 0
        }

        startTimeout(); // Start timeout for the view

        // CREATELEAF (Set parent to highQC.node if exists, else root)
        Node curProposal = new Node(highQC.getNode(), command);
        System.out.println("[LEADER] Created proposal node with id " + curProposal.getId() + " and parent " + (highQC.getNode() != null ? highQC.getNode().getId() : "null"));

        // Create MSG(PREPARE, curProposal, highQC)
        MSG msg = new MSG(PHASE_PREPARE, curProposal, highQC, curRound.get());

        // Broadcast message to replicas
        broadcast(MSG.serialize(msg), timeoutMs);
    }

    /**
     * Handle PREPARE message at replica:
     * 1. Check if proposal is safe (extends from lockedQC or has higher view than lockedQC)
     * 2. If safe, send PREPARE_VOTE to leader
     */
    private void handlePrepare(MSG msg) throws Exception {
        if (msg == null) return;

        System.out.println("[REPLICA] Received PREPARE for node " + msg.getNode().getId());

        // If proposal is safe and extends from lockedQC, send PREPARE_VOTE to leader
        if (safeNode(msg.getNode(), msg.getJustification()) && msg.getNode().getParent().equals(msg.getJustification().getNode())) {
            
            // Create MSG(PREPARE, m.node, null)
            MSG voteMsg = new MSG(PHASE_PREPARE_VOTE, msg.getNode(), null, msg.getViewNumber());

            // VOTEMSG(PREPARE, m.node, null    )
            voteMsg.setPartialSignature(null); // TODO
            sendTo(currentLeaderId(), MSG.serialize(voteMsg), 500);
        }
    }

    /**
     * Handle PREPARE_VOTE at leader:
     * 1. Collect vote and signatures
     * 2. If quorum (2f+1) reached, create prepareQC and broadcast PRE-COMMIT with prepareQC as justification
     */
    private void preCommitPhase(MSG voteMSG) throws Exception {
        if (!isLeader()) return;

        System.out.println("[LEADER] Received PREPARE_VOTE for node " + voteMSG.getNode().getId());
        String nodeId = voteMSG.getNode().getId();
        // Add vote to collection and check if we have quorum
        collectVote(nodeId, voteMSG, 500);
        if (votes.get(nodeId).size() >= n - f) { 
            
            // Create QC with collected votes
            QuorumCertificate qc = new QuorumCertificate(votes.get(nodeId)); //TODO
            prepareQC = qc;

            // Create MSG(PRE-COMMIT, null, prepareQC)
            MSG msg = new MSG(PHASE_PRECOMMIT, null, prepareQC, curRound.get());
            broadcast(MSG.serialize(msg), 500);
        }
    }

    /**
     * Handle PRE-COMMIT at replica:
    */
    private void handlePreCommit(MSG msg) throws Exception {
        if (msg == null) return;

        System.out.println("[REPLICA] Received PRE-COMMIT for node " + (msg.getNode() != null ? msg.getNode().getId() : "null"));

        // If proposal is safe, send PRE-COMMIT_VOTE to leader
        prepareQC = msg.getJustification(); //TODO

        // Create VOTEMSG(PRE-COMMIT_VOTE, m.node, null)
        MSG voteMsg = new MSG(PHASE_PRECOMMIT_VOTE, msg.getNode(), null, msg.getViewNumber());  

        // TODO: Add partial signature to voteMsg
        voteMsg.setPartialSignature(null);

        // Send vote to leader
        sendTo(currentLeaderId(), MSG.serialize(voteMsg), 500);
    }

    /**
     * Handle PRE-COMMIT_VOTE at leader:
     * 1. Collect vote and signatures
     * 2. If quorum (2f+1) reached, create precommitQC and broadcast COMMIT with precommitQC as justification
     */
    private void commitPhase(MSG voteMSG) throws Exception {
        if (!isLeader()) return;

        System.out.println("[LEADER] Received PRECOMMIT_VOTE for proposal " + voteMSG.getNode().getId());
        String nodeId = voteMSG.getNode().getId();
        // Add vote to collection and check if we have quorum
        collectVote(nodeId, voteMSG, 500);
        if (votes.get(nodeId).size() >= n - f) {
            
            // Create QC with collected votes
            QuorumCertificate qc = new QuorumCertificate(votes.get(nodeId)); // TODO
            precommitQC = qc; // TODO

            // Create MSG(COMMIT, null, precommitQC)
            MSG msg = new MSG(PHASE_COMMIT, null, precommitQC, curRound.get());
            broadcast(MSG.serialize(msg), 500);
        }
    }

    /**
     * Handle COMMIT at replica:
     * 1. Update lockedQC to precommitQC
     * 2. Send COMMIT_VOTE to leader
     */
    private void handleCommit(MSG msg) throws Exception {
        if (msg == null) return;

        System.out.println("[REPLICA] Received COMMIT for proposal " + msg.getNode().getId());

        // TODO: Verify precommitQC and that it justifies the proposal
        lockedQC = msg.getJustification(); 

        // Create VOTEMSG(COMMIT_VOTE, node, null)
        MSG voteMsg = new MSG(PHASE_COMMIT_VOTE, msg.getNode(), null, msg.getViewNumber());
        sendTo(currentLeaderId(), MSG.serialize(voteMsg), 500); //TODO
    }

    /**
     * Handle COMMIT_VOTE at leader:
     * 1. Collect vote and signatures
     * 2. If quorum (2f+1) reached, create commitQC and broadcast DECIDE with commitQC as justification
     */
    private void decidePhase(MSG voteMSG) throws Exception {
        if (!isLeader()) return;
        String nodeId = voteMSG.getNode().getId();  
        System.out.println("[LEADER] Received COMMIT_VOTE for proposal " + nodeId);
        
        // Add vote to collection and check if we have quorum
        collectVote(nodeId, voteMSG, 500);
        if (votes.get(nodeId).size() >= n - f) {

            QuorumCertificate qc = new QuorumCertificate(votes.get(nodeId)); //TODO
            commitQC = qc;

            MSG msg = new MSG(PHASE_DECIDE, null, commitQC, curRound.get());
            broadcast(MSG.serialize(msg), 500);
        }
    }
    
    private void handleDecide(MSG msg) throws Exception {

        System.out.println("Received DECIDE for proposal " + msg.getNode().getId());
        
        // TODO verify commitQC and that it justifies the proposal

        // Execute the command and append to ledger
        ledger.add(msg.getNode());
    }

    private void startTimeout() {
        new Thread(() -> {
            try {
                Thread.sleep(10000); // 10-second timeout
                System.out.println("[REPLICA] Timeout occurred for view " + curRound.get());
                nextView(); // Transition to the next view
            } catch (Exception e) {
                e.printStackTrace();
            }
        }).start();
    }

    private void nextView() throws Exception {
        curRound.incrementAndGet(); // Move to the next view
        System.out.println("[REPLICA] Transitioning to view " + curRound.get());
        sendNewViewMessage(); // Send new-view message to the new leader
    }

    private void handleNewViewMessages() throws Exception {
        List<MSG> newViewMessages = waitForQuorum("new-view", curRound.get() - 1);

        // Select the highest QC from the new-view messages
        highQC = newViewMessages.stream()
                .map(MSG::getJustification)
                .max(Comparator.comparingInt(QuorumCertificate::getViewNumber))
                .orElse(null);

        System.out.println("[LEADER] Received quorum of new-view messages for view " + curRound.get());
        System.out.println("[LEADER] Selected highQC with viewNumber " + (highQC != null ? highQC.getViewNumber() : "null"));

        // Start the prepare phase
        preparePhase(null, "Command for view " + curRound.get(), 5000);
    }

    private void sendNewViewMessage() throws Exception {
        QuorumCertificate justify = lockedQC != null ? lockedQC : new QuorumCertificate(null);
        MSG newViewMsg = new MSG(PHASE_NEW_VIEW, null, justify, curRound.get());
        sendTo(currentLeaderId(), MSG.serialize(newViewMsg), 500);
    }

    // receive handlers - this should be run in a background thread by caller
    public void onReceive(byte[] data) throws Exception {

        MSG msg = MSG.deserialize(data);
        String typ = msg.getType();

        System.out.println("Received message with type " + typ);
        switch (typ) {
            case PHASE_PREPARE:
                if (matchingMsg(msg, PHASE_PREPARE, curRound.get())) {
                    handlePrepare(msg);
                }
                break;
            case PHASE_PREPARE_VOTE:
                if (matchingMsg(msg, PHASE_PREPARE_VOTE, curRound.get())) {
                    preCommitPhase(msg);
                }
                break;
            case PHASE_PRECOMMIT:

                handlePreCommit(msg);
                break;
            case PHASE_PRECOMMIT_VOTE:
                if (matchingMsg(msg, PHASE_PRECOMMIT_VOTE, curRound.get())) {
                    commitPhase(msg);
                }
                break;
            case PHASE_COMMIT:
                handleCommit(msg);
                break;
            case PHASE_COMMIT_VOTE:
                if (matchingMsg(msg, PHASE_COMMIT_VOTE, curRound.get())) {
                    decidePhase(msg);
                }
                break;
            case PHASE_DECIDE:
                if (matchingMsg(msg, PHASE_DECIDE, curRound.get())) {
                    handleDecide(msg);
                }
                break;
            case PHASE_NEW_VIEW:
                if (isLeader() && curRound.get() == msg.getViewNumber() + 1) {
                    handleNewViewMessages();
                }
                break;
            default:
                System.out.println("Unknown message type: " + typ);
                break;
                }
    }


    /**
     * Check if a proposal is safe to vote for, based on the lockedQC.
     * A proposal is safe if it extends from the lockedQC's node or has a higher view than the lockedQC.
     */
    private boolean safeNode(Node node, QuorumCertificate qc) {

        // If no lockedQC, any proposal is safe (root)
        if (lockedQC == null) return true;

        // Check if node extends from lockedQC.node or has higher view than lockedQC
        return node.getParent() != null && node.getParent().equals(qc.getNode()) || qc.getViewNumber() > getLockedQCViewNumber();
    }

    private boolean matchingMsg(MSG msg, String type, int viewNumber) {
        return msg.getType().equals(type) && msg.getViewNumber() == viewNumber;
    }

    /**
     * Get the highest prepareQC from the set of prepareQCs known to this replica.
     * This is used when a new view starts and the leader needs to propose a new block.
     */
    private QuorumCertificate getHighestPrepareQC(Set<QuorumCertificate> prepareQCs) {
        if (prepareQCs == null || prepareQCs.isEmpty()) return new QuorumCertificate(null);

        for (QuorumCertificate qc : prepareQCs) {
            if (highQC == null || qc.getViewNumber() > highQC.getViewNumber()) {
                highQC = qc;
            }
        }
        return highQC;
    }

    /**
     * Get the view number of the locked QC, or 0 if no locked QC.
     */
    private int getLockedQCViewNumber() {
        return lockedQC != null ? lockedQC.getViewNumber() : 0;
    }

    private String generateId() {
        long seq = System.currentTimeMillis();
        return id + "-" + seq;
    }

    /**
     * Collect signatures from votes for a given proposal.
     * Each voter signs the hash of the block.
     */
    private List<byte[]> collectSignatures(String proposalId) {
        List<byte[]> signatures = new ArrayList<>();
        return signatures;
    }

    private void collectVote(String nodeId, MSG voteMsg, int timeoutMs) throws Exception {
        System.out.println("[LEADER] Collected vote for proposal " + nodeId);
        votes.computeIfAbsent(nodeId, k -> ConcurrentHashMap.newKeySet());
        votes.get(nodeId).add(voteMsg);
        System.out.println("[LEADER] Total votes for proposal " + nodeId + ": " + votes.get(nodeId).size());
    }

    private List<MSG> waitForQuorum(String type, int viewNumber) throws InterruptedException {
        List<MSG> quorumMessages = Collections.synchronizedList(new ArrayList<>());
        Object lock = new Object();

        // Start a thread to collect messages
        Thread collectorThread = new Thread(() -> {
            while (quorumMessages.size() < n - f) {
                synchronized (messages) {
                    for (MSG msg : messages.values()) {
                        if (matchingMsg(msg, type, viewNumber) && !quorumMessages.contains(msg)) {
                            quorumMessages.add(msg);
                            if (quorumMessages.size() >= n - f) {
                                synchronized (lock) {
                                    lock.notify(); // Notify the waiting thread
                                }
                                break;
                            }
                        }
                    }
                }
            }
        });

        collectorThread.start();

        // Wait for the quorum to be reached
        synchronized (lock) {
            while (quorumMessages.size() < n - f) {
                lock.wait();
            }
        }

        return quorumMessages;
    }

    // broadcast, sendTo, getLedger unchanged except ledger type
    private void broadcast(byte[] msg, int timeoutMs) throws Exception {
        MSG deserializedMsg = MSG.deserialize(msg);
        System.out.println("Broadcasting to all members: " + deserializedMsg);
        for (String m : members) {
            sendTo(m, msg, timeoutMs);
        }
    }

    private void sendTo(String destId, byte[] data, int timeoutMs) throws Exception {
        String host = hosts.get(destId);
        Integer port = ports.get(destId);
        if (host == null || port == null) return;

        MSG deserializedMsg = MSG.deserialize(data);
        System.out.println("Sending to " + destId + ": " + deserializedMsg);
        AuthenticatedPerfectLink.sendWithAck(host, port, data, id, privKey, timeoutMs);
    }

    public List<Node> getLedger() { return Collections.unmodifiableList(ledger); }
}