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

public class HotStuffImpl {

    private final List<Node> ledger = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Set<MSG>> votes = new ConcurrentHashMap<>();
    private final Map<String, MSG> messages = new ConcurrentHashMap<>();
    private final Map<String, Node> blocksById = new ConcurrentHashMap<>();
    private final AtomicInteger curRound = new AtomicInteger(0);
    private final AtomicLong lockRound = new AtomicLong(0L);
    private final String id;
    private final PrivateKey privKey;
    private final KeyPair keyPair;
    private final List<String> members;
    private final Map<String, String> hosts;
    private final Map<String, Integer> ports;
    private final int n;
    private final int f;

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
    private QuorumCertificate lockedQC = null;

    public HotStuffImpl(String id, KeyPair keyPair) {
        this.id = id;
        this.privKey = keyPair.getPrivate();
        this.keyPair = keyPair;

        this.members = new ArrayList<>(Membership.getMembersPorts().keySet());
        Collections.sort(this.members);
        this.ports = Membership.getMembersPorts();
        this.hosts = Membership.getMembersHosts();
        this.n = members.size();
        this.f = (n - 1) / 3;
    }

    public String getId() {
        return id;
    }

    public PrivateKey getPrivateKey() {
        return privKey;
    }

    public boolean isLeader() {
        return id.equals(currentLeaderId());
    }

    public boolean isLeader(int view) {
        return id.equals(currentLeaderId(view));
    }

    public int currentLeaderIndex() {
        return curRound.get() % n;
    }

    public String currentLeaderId() {
        return members.get(currentLeaderIndex());
    }

    public String currentLeaderId(int view) {
        return members.get(view % n);
    }

    /**
     * Line 2-6: Leader's prepare phase
     * For view 0 (bootstrap): skip new-view collection, propose immediately
     * For view > 0: wait for new-view quorum before proposing
     */
    public void preparePhase(String command, int timeoutMs) throws Exception {
        if (!isLeader()) return;

        int view = curRound.get();
        System.out.println("[LEADER] Starting prepare phase for view " + view + " with command: " + command);

        // Line 3-4: Wait for (n-f) new-view messages (skip for view 0)
        if (view > 0) {
            System.out.println("[LEADER] Waiting for new-view quorum for view " + view + "...");
            List<MSG> newViewMessages = waitForQuorum(PHASE_NEW_VIEW, view - 1);
            
            highQC = newViewMessages.stream()
                    .map(MSG::getJustification)
                    .filter(Objects::nonNull)
                    .max(Comparator.comparingInt(QuorumCertificate::getViewNumber))
                    .orElse(null);
            
            System.out.println("[LEADER] Collected new-view quorum. Selected highQC with viewNumber: " + 
                          (highQC != null ? highQC.getViewNumber() : "null"));
        } else {
            // Bootstrap: no previous view, use genesis
            System.out.println("[LEADER] Bootstrap for view 0, using genesis QC");
            highQC = new QuorumCertificate(null);
        }

        // Start timeout for this view
        startTimeout();

        // Line 5: createLeaf(highQC.node, client's command)
        Node curProposal = new Node(highQC.getNode(), command);
        System.out.println("[LEADER] Created proposal node with id " + curProposal.getId() + 
                      " and parent " + (highQC.getNode() != null ? highQC.getNode().getId() : "GENESIS"));

        // Line 6: broadcast Msg(prepare, curProposal, highQC)
        MSG msg = new MSG(PHASE_PREPARE, curProposal, highQC, view, id);
        broadcast(MSG.serialize(msg), timeoutMs);
    }


    /**
     * Line 7-10: Replica handles PREPARE message
     */
    private void handlePrepare(MSG msg) throws Exception {
        if (msg == null) return;

        // Line 8: verify message from leader(curView)
        if (!msg.getFrom().equals(currentLeaderId(curRound.get()))) {
            System.err.println("[REPLICA] Ignoring PREPARE from non-leader: " + msg.getFrom());
            return;
        }

        System.out.println("[REPLICA] Received PREPARE from leader " + msg.getFrom() + " for node " + msg.getNode().getId());

        // Line 9: if m.node extends from m.justify.node ∧ safeNode(m.node, m.justify)
        if (msg.getNode().getParent().equals(msg.getJustification().getNode()) && 
            safeNode(msg.getNode(), msg.getJustification())) {
            
            // Line 10: send voteMsg(prepare, m.node, ⊥) to leader(curView)
            MSG voteMsg = new MSG(PHASE_PREPARE_VOTE, msg.getNode(), null, msg.getViewNumber(), id);
            voteMsg.setPartialSignature(null); // TODO: add signature
            sendTo(currentLeaderId(), MSG.serialize(voteMsg), 500);
        }
    }

    /**
     * Line 11-14: Leader handles PREPARE votes and broadcasts PRE-COMMIT
     */
    private void preCommitPhase(MSG voteMSG) throws Exception {
        if (!isLeader()) return;

        System.out.println("[LEADER] Received PREPARE_VOTE from " + voteMSG.getFrom() + " for node " + voteMSG.getNode().getId());
        String nodeId = voteMSG.getNode().getId();
        
        // Line 12: wait for (n-f) votes
        collectVote(nodeId, voteMSG, 500);
        if (votes.get(nodeId).size() >= n - f) {
            
            // Line 13: prepareQC ← QC(V)
            QuorumCertificate qc = new QuorumCertificate(votes.get(nodeId));
            prepareQC = qc;

            // Line 14: broadcast Msg(pre-commit, ⊥, prepareQC)
            MSG msg = new MSG(PHASE_PRECOMMIT, null, prepareQC, curRound.get(), id);
            broadcast(MSG.serialize(msg), 500);
        }
    }

    /**
     * Line 15-18: Replica handles PRE-COMMIT message
     */
    private void handlePreCommit(MSG msg) throws Exception {
        if (msg == null) return;

        // Line 16: verify message from leader(curView) and matchingQC
        if (!msg.getFrom().equals(currentLeaderId(curRound.get()))) {
            System.err.println("[REPLICA] Ignoring PRE-COMMIT from non-leader: " + msg.getFrom());
            return;
        }

        if (!matchingQC(msg.getJustification(), PHASE_PREPARE, curRound.get())) {
            System.err.println("[REPLICA] PRE-COMMIT QC does not match PREPARE phase");
            return;
        }

        System.out.println("[REPLICA] Received PRE-COMMIT from leader " + msg.getFrom());

        // Line 17: prepareQC ← m.justify
        prepareQC = msg.getJustification();

        // Line 18: send voteMsg(pre-commit, m.justify.node, ⊥) to leader(curView)
        MSG voteMsg = new MSG(PHASE_PRECOMMIT_VOTE, msg.getJustification().getNode(), null, msg.getViewNumber(), id);
        voteMsg.setPartialSignature(null);
        sendTo(currentLeaderId(), MSG.serialize(voteMsg), 500);
    }

    /**
     * Line 19-22: Leader handles PRE-COMMIT votes and broadcasts COMMIT
     */
    private void commitPhase(MSG voteMSG) throws Exception {
        if (!isLeader()) return;

        System.out.println("[LEADER] Received PRECOMMIT_VOTE from " + voteMSG.getFrom() + " for proposal " + voteMSG.getNode().getId());
        String nodeId = voteMSG.getNode().getId();
        
        // Line 20: wait for (n-f) votes
        collectVote(nodeId, voteMSG, 500);
        if (votes.get(nodeId).size() >= n - f) {
            
            // Line 21: precommitQC ← QC(V)
            QuorumCertificate qc = new QuorumCertificate(votes.get(nodeId));
            precommitQC = qc;

            // Line 22: broadcast Msg(commit, ⊥, precommitQC)
            MSG msg = new MSG(PHASE_COMMIT, null, precommitQC, curRound.get(), id);
            broadcast(MSG.serialize(msg), 500);
        }
    }

    /**
     * Line 23-26: Replica handles COMMIT message
     */
    private void handleCommit(MSG msg) throws Exception {
        if (msg == null) return;

        // Line 24: verify message from leader(curView) and matchingQC
        if (!msg.getFrom().equals(currentLeaderId(curRound.get()))) {
            System.err.println("[REPLICA] Ignoring COMMIT from non-leader: " + msg.getFrom());
            return;
        }

        if (!matchingQC(msg.getJustification(), PHASE_PRECOMMIT, curRound.get())) {
            System.err.println("[REPLICA] COMMIT QC does not match PRE-COMMIT phase");
            return;
        }

        System.out.println("[REPLICA] Received COMMIT from leader " + msg.getFrom());

        // Line 25: lockedQC ← m.justify
        lockedQC = msg.getJustification();

        // Line 26: send voteMsg(commit, m.justify.node, ⊥) to leader(curView)
        MSG voteMsg = new MSG(PHASE_COMMIT_VOTE, msg.getJustification().getNode(), null, msg.getViewNumber(), id);
        sendTo(currentLeaderId(), MSG.serialize(voteMsg), 500);
    }

    /**
     * Line 27-30: Leader handles COMMIT votes and broadcasts DECIDE
     */
    private void decidePhase(MSG voteMSG) throws Exception {
        if (!isLeader()) return;
        
        String nodeId = voteMSG.getNode().getId();
        System.out.println("[LEADER] Received COMMIT_VOTE from " + voteMSG.getFrom() + " for proposal " + nodeId);
        
        // Line 28: wait for (n-f) votes
        collectVote(nodeId, voteMSG, 500);
        if (votes.get(nodeId).size() >= n - f) {

            // Line 29: commitQC ← QC(V)
            QuorumCertificate qc = new QuorumCertificate(votes.get(nodeId));
            commitQC = qc;

            // Line 30: broadcast Msg(decide, ⊥, commitQC)
            MSG msg = new MSG(PHASE_DECIDE, null, commitQC, curRound.get(), id);
            broadcast(MSG.serialize(msg), 500);
        }
    }
    
    /**
     * Line 31-34: Replica handles DECIDE message
     */
    private void handleDecide(MSG msg) throws Exception {
        // Line 32-33: verify message from leader(curView) and matchingQC
        if (!msg.getFrom().equals(currentLeaderId(curRound.get()))) {
            System.err.println("[REPLICA] Ignoring DECIDE from non-leader: " + msg.getFrom());
            return;
        }

        if (!matchingQC(msg.getJustification(), PHASE_COMMIT, curRound.get())) {
            System.err.println("[REPLICA] DECIDE QC does not match COMMIT phase");
            return;
        }

        System.out.println("[REPLICA] Received DECIDE from leader " + msg.getFrom() + " for proposal " + msg.getJustification().getNode().getId());
        
        // Line 34: execute new commands through m.justify.node
        ledger.add(msg.getJustification().getNode());
        System.out.println("[REPLICA] Committed proposal to ledger. Ledger size: " + ledger.size());
    }

    private void startTimeout() {
        new Thread(() -> {
            try {
                Thread.sleep(10000); // 10-second timeout
                System.out.println("[REPLICA] Timeout occurred for view " + curRound.get());
                nextView(); // Line 35: nextView interrupt
            } catch (Exception e) {
                e.printStackTrace();
            }
        }).start();
    }

    /**
     * Line 35-36: nextView interrupt handler
     */
    private void nextView() throws Exception {
        int oldView = curRound.get();
        curRound.incrementAndGet();
        int newView = curRound.get();
        
        System.out.println("[REPLICA] Timeout in view " + oldView + ", transitioning to view " + newView);
        
        // Send NEW_VIEW message to leader of next view
        sendNewViewMessage();
    }

    /**
     * Line 36: send Msg(new-view, ⊥, prepareQC) to leader(curView + 1)
     */
    private void sendNewViewMessage() throws Exception {
        int targetView = curRound.get();
        QuorumCertificate justify = prepareQC != null ? prepareQC : new QuorumCertificate(null);
        
        MSG newViewMsg = new MSG(PHASE_NEW_VIEW, null, justify, targetView - 1, id);
        String leaderOfNextView = currentLeaderId(targetView);
        
        System.out.println("[REPLICA] Sending NEW_VIEW(view=" + (targetView - 1) + ") to leader " + leaderOfNextView);
        sendTo(leaderOfNextView, MSG.serialize(newViewMsg), 500);
    }

    public void onReceive(byte[] data) throws Exception {
        MSG msg = MSG.deserialize(data);
        String typ = msg.getType();

        System.out.println("Received message with type " + typ + " from " + msg.getFrom() + " for view " + msg.getViewNumber());
        
        switch (typ) {
            case PHASE_PREPARE:
                if (matchingMsg(msg, PHASE_PREPARE, curRound.get())) {
                    handlePrepare(msg);
                } else {
                    System.out.println("[REPLICA] Ignoring PREPARE for view " + msg.getViewNumber() + 
                                 " (current view: " + curRound.get() + ")");
                }
                break;
            case PHASE_PREPARE_VOTE:
                if (matchingMsg(msg, PHASE_PREPARE_VOTE, curRound.get())) {
                    preCommitPhase(msg);
                }
                break;
            case PHASE_PRECOMMIT:
                if (matchingMsg(msg, PHASE_PRECOMMIT, curRound.get())) {
                    handlePreCommit(msg);
                }
                break;
            case PHASE_PRECOMMIT_VOTE:
                if (matchingMsg(msg, PHASE_PRECOMMIT_VOTE, curRound.get())) {
                    commitPhase(msg);
                }
                break;
            case PHASE_COMMIT:
                if (matchingMsg(msg, PHASE_COMMIT, curRound.get())) {
                    handleCommit(msg);
                }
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
                // Leader: collect new-view messages, then start prepare phase
                if (isLeader(msg.getViewNumber() + 1)) {
                    storeMessage(msg);
                    if (msg.getViewNumber() + 1 == curRound.get()) {
                        try {
                            preparePhase("Command for view " + curRound.get(), 5000);
                        } catch (InterruptedException e) {
                            System.out.println("[LEADER] Interrupted during prepare phase: " + e.getMessage());
                        }
                    } else {
                        System.out.println("[LEADER] Queued NEW_VIEW for view " + (msg.getViewNumber() + 1));
                    }
                }
                break;
            default:
                System.out.println("Unknown message type: " + typ);
                break;
        }
    }

    private void storeMessage(MSG msg) {
        messages.put(msg.getFrom() + "_" + msg.getType() + "_" + msg.getViewNumber(), msg);
    }

    /**
     * Check if a proposal is safe to vote for, based on the lockedQC.
     */
    private boolean safeNode(Node node, QuorumCertificate qc) {
        if (lockedQC == null) return true;
        return node.getParent() != null && node.getParent().equals(qc.getNode()) || qc.getViewNumber() > getLockedQCViewNumber();
    }

    private boolean matchingMsg(MSG msg, String type, int viewNumber) {
        return msg.getType().equals(type) && msg.getViewNumber() == viewNumber;
    }

    /**
     * Check if QC matches the expected phase and view number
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

    private boolean matchingQC(QuorumCertificate qc, String type, int viewNumber) {
        if (qc == null || qc.getNode() == null) return false;

        return qc.getViewNumber() == viewNumber && qc.getType().equals(type);
    }

    private void collectVote(String nodeId, MSG voteMsg, int timeoutMs) throws Exception {
        System.out.println("[LEADER] Collected vote from " + voteMsg.getFrom() + " for proposal " + nodeId);
        votes.computeIfAbsent(nodeId, k -> ConcurrentHashMap.newKeySet());
        votes.get(nodeId).add(voteMsg);
        System.out.println("[LEADER] Total votes for proposal " + nodeId + ": " + votes.get(nodeId).size());
    }

    private List<MSG> waitForQuorum(String type, int viewNumber) throws InterruptedException {
        List<MSG> quorumMessages = Collections.synchronizedList(new ArrayList<>());
        Object lock = new Object();

        Thread collectorThread = new Thread(() -> {
            while (quorumMessages.size() < n - f) {
                synchronized (messages) {
                    for (MSG msg : messages.values()) {
                        if (matchingMsg(msg, type, viewNumber) && !quorumMessages.contains(msg)) {
                            quorumMessages.add(msg);
                            if (quorumMessages.size() >= n - f) {
                                synchronized (lock) {
                                    lock.notify();
                                }
                                break;
                            }
                        }
                    }
                }
            }
        });

        collectorThread.start();

        synchronized (lock) {
            while (quorumMessages.size() < n - f) {
                lock.wait();
            }
        }

        return quorumMessages;
    }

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

    public List<Node> getLedger() { 
        return Collections.unmodifiableList(ledger); 
    }
}