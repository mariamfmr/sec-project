package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.network.AuthenticatedPerfectLink;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.hotstuff.Proposal;
import pt.tecnico.depchain.membership.Membership;
import pt.tecnico.depchain.crypto.SignatureEntry;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

// TODO do a wait until received quorum of votes instead of just counting them in collectVote, to avoid busy waiting
// Replicas have 1 vote per round
// Tirar timeoutms

/*
  - leader rotation round-robin
  - propose -> replicas send VOTE to leader
  - leader collects quorum (2f+1) -> broadcasts DECIDE
  - each node appends decided Proposal to ledger
*/
public class HotStuffImpl {

    private final List<Proposal> ledger = Collections.synchronizedList(new ArrayList<>()); // Stores all committed proposals in order
    private final Map<String, Proposal> proposals = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> votes = new ConcurrentHashMap<>();
    private final Map<String, Block> blocksById = new ConcurrentHashMap<>();
    private final AtomicInteger curRound = new AtomicInteger(0);
    private final AtomicLong lockRound = new AtomicLong(0L); // lock round per replica
    private final String id;
    private final PrivateKey privKey;
    private final KeyPair keyPair;
    private final byte[] macKey;
    private final List<String> members;
    private final Map<String, String> hosts;
    private final Map<String, Integer> ports;
    private final int n;
    private final int f;

    public HotStuffImpl(String id, byte[] macKey, KeyPair keyPair) {
        this.id = id;
        this.privKey = keyPair.getPrivate();
        this.keyPair = keyPair;
        this.macKey = macKey;
        // load members from Membership
        this.members = new ArrayList<>(Membership.getMembersPorts().keySet());
        Collections.sort(this.members); // deterministic order
        this.ports = Membership.getMembersPorts();
        this.hosts = Membership.getMembersHosts();
        this.n = members.size();
        this.f = (n - 1) / 3;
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

    // Store QCs for each phase
    private final Map<String, QuorumCertificate> prepareQCs = new ConcurrentHashMap<>();
    private final Map<String, QuorumCertificate> precommitQCs = new ConcurrentHashMap<>();
    private final Map<String, QuorumCertificate> commitQCs = new ConcurrentHashMap<>();

    // Store locked QC
    private QuorumCertificate lockedQC = null;

    public void propose(String value, int timeoutMs) throws Exception {
        if (!isLeader()) return; // Only leader can propose
        System.out.println("[LEADER] Proposing value: " + value);

        // Select highQC (highest prepareQC known)
        QuorumCertificate highQC = getHighestPrepareQC();
        String parentId = (highQC != null) ? highQC.getBlockId() : (ledger.isEmpty() ? null : ledger.get(ledger.size() - 1).getBlock().getId());

        Block block = new Block(generateId(), parentId, Collections.singleton(value), curRound.get());
        Proposal proposal = new Proposal(block, highQC, curRound.get());

        proposals.put(block.getId(), proposal);
        blocksById.put(block.getId(), block);

        // Broadcast prepare phase
        broadcast(encodeMessage(PHASE_PREPARE, proposal), timeoutMs);
    }

    // receive handlers - this should be run in a background thread by caller
    // Expect raw to be "senderId|HS:TYPE:round:proposalId[:value]"
    public void onReceive(String raw) throws Exception {
        System.out.println("(onReceive) raw message: " + raw);
        // format: senderId|HS:TYPE:round:proposalId[:value]
        String sender = "unknown";
        if (raw.contains("|")) {
            sender = raw.substring(0, raw.indexOf("|"));
            raw = raw.substring(raw.indexOf("|") + 1);
        }
        String[] parts = raw.split(":", 5);
        if (parts.length < 4 || !parts[0].equals("HS")) return;
        String typ = parts[1];
        int r = Integer.parseInt(parts[2]);
        String proposalId = parts[3];
        String value = parts.length >=5 ? parts[4] : "";

        switch (typ) {
            case PHASE_PREPARE:
                handlePrepare(sender, proposalId, value, r);
                break;
            case PHASE_PREPARE_VOTE:
                handlePrepareVote(sender, proposalId, value, r);
                break;
            case PHASE_PRECOMMIT:
                handlePreCommit(sender, proposalId, value, r);
                break;
            case PHASE_PRECOMMIT_VOTE:
                handlePreCommitVote(sender, proposalId, value, r);
                break;
            case PHASE_COMMIT:
                handleCommit(sender, proposalId, value, r);
                break;
            case PHASE_COMMIT_VOTE:
                handleCommitVote(sender, proposalId, value, r);
                break;
            case PHASE_DECIDE:
                handleDecide(sender, proposalId, value, r);
                break;
            default:
                break;
                }
    }

    private void handlePrepare(String sender, String proposalId, String value, int round) throws Exception {
        System.out.println("Received PREPARE for proposal " + proposalId + " from " + sender);
        Proposal proposal = proposals.get(proposalId);
        if (proposal == null) return;

        long currentLockRound = lockedQC != null ? getLockedQCViewNumber() : 0L;
        if (safeNode(proposal) && proposal.getBlock().getParent().equals(proposal.getJustification().getBlockId())) {
            // Send prepare vote to leader
            sendTo(currentLeaderId(), encodeMessage(PHASE_PREPARE_VOTE, proposal), 500);
        }
    }

    private void handlePrepareVote(String sender, String proposalId, String value, int round) throws Exception {
        // Only leader collects votes
        if (!isLeader()) return;

        // check if vote's round equals current round
        if (round != curRound.get()) {
            System.out.println("[LEADER] Received PREPARE_VOTE for proposal " + proposalId + " from " + sender + " with wrong round");
            return;
        }

        System.out.println("[LEADER] Received PREPARE_VOTE for proposal " + proposalId + " from " + sender);
        collectVote(proposalId, sender, value, 500);
        if (votes.get(proposalId).size() >= n - f) { // Only when we have enough prepares we can move to precommit
            QuorumCertificate qc = new QuorumCertificate(proposalId, collectSignatures(proposalId));
            prepareQCs.put(proposalId, qc);
            broadcast(encodeMessage(PHASE_PRECOMMIT, proposals.get(proposalId)), 500);
        }
    }

    private void handlePreCommit(String sender, String proposalId, String value, int round) throws Exception {
        System.out.println("Received PRECOMMIT for proposal " + proposalId + " from " + sender);
        Proposal proposal = proposals.get(proposalId);
        if (proposal == null) return;

        // Accept and send pre-commit vote
        sendTo(currentLeaderId(), encodeMessage(PHASE_PRECOMMIT_VOTE, proposal), 500);
    }

    private void handlePreCommitVote(String sender, String proposalId, String value, int round) throws Exception {
        System.out.println("Received PRECOMMIT_VOTE for proposal " + proposalId + " from " + sender);
        collectVote(proposalId, sender, value,  500);
        if (votes.get(proposalId).size() >= n - f) {
            QuorumCertificate qc = new QuorumCertificate(proposalId, collectSignatures(proposalId));
            precommitQCs.put(proposalId, qc);
            broadcast(encodeMessage(PHASE_COMMIT, proposals.get(proposalId)), 500);
        }
    }

    private void handleCommit(String sender, String proposalId, String value, int round) throws Exception {
        System.out.println("Received COMMIT for proposal " + proposalId + " from " + sender);
        Proposal proposal = proposals.get(proposalId);
        if (proposal == null) return;

        // Accept and send commit vote, update lockedQC if needed
        long currentLockRound = lockedQC != null ? getLockedQCViewNumber() : 0L;
        if (true) {
            sendTo(currentLeaderId(), encodeMessage(PHASE_COMMIT_VOTE, proposal), 500);
            if (shouldUpdateLock(proposal, currentLockRound, blocksById)) { // decide if replica should vote and update their lock.
                lockedQC = precommitQCs.get(proposalId); // Lock on precommitQC
                lockRound.set(updateLock(proposal, blocksById));
            }
        }
    }

    private void handleCommitVote(String sender, String proposalId, String value, int round) throws Exception {
        System.out.println("Received COMMIT_VOTE for proposal " + proposalId + " from " + sender);
        collectVote(proposalId, sender, value,  500);
        if (votes.get(proposalId).size() >= n - f) {
            QuorumCertificate qc = new QuorumCertificate(proposalId, collectSignatures(proposalId));
            commitQCs.put(proposalId, qc);
            broadcast(encodeMessage(PHASE_DECIDE, proposals.get(proposalId)), 500);
        }
    }

    private void handleDecide(String sender, String proposalId, String value, int round) throws Exception {
        System.out.println("Received DECIDE for proposal " + proposalId + " from " + sender);
        Proposal proposal = proposals.get(proposalId);
        if (proposal != null) {
            ledger.add(proposal);
            curRound.incrementAndGet();
        }
    }

    private boolean safeNode(Proposal proposal) {
        // Accept if proposal.justify.round > lockedQC.round OR proposal extends from lockedQC.node
        if (lockedQC == null) return true;
        return proposal.justification != null && (
            proposal.getRoundNumber() > getLockedQCViewNumber() ||
            proposal.getBlock().getParent().equals(lockedQC.getBlockId())
        );
    }

    private int getLockedQCViewNumber() {
        Proposal lockedProposal = proposals.get(lockedQC.getBlockId());
        return lockedProposal != null ? lockedProposal.getRoundNumber() : 0;
    }

    private String generateId() {
        long seq = System.currentTimeMillis();
        return id + "-" + seq;
    }

    // Utility: encode message (simplified)
    private String encodeMessage(String phase, Proposal proposal) {
        return "HS:" + phase + ":" + proposal.getRoundNumber() + ":" + proposal.getBlock().getId() + ":" + proposal.getBlock().getCommands().iterator().next();
    }

    /**
     * Collect signatures from votes for a given proposal.
     * Each voter signs the hash of the block.
     */
    private List<SignatureEntry> collectSignatures(String proposalId) {
        System.out.println("Collecting signatures for proposal " + proposalId);
        Proposal proposal = proposals.get(proposalId);
        if (proposal == null) return Collections.emptyList();

        Block block = proposal.getBlock();
        if (block == null) return Collections.emptyList();

        Set<String> voterIds = votes.getOrDefault(proposalId, Collections.emptySet());
        List<SignatureEntry> signatures = new ArrayList<>();

        byte[] blockData;
        try {
            // Serialize block data for hashing (simple: id + parent + round + commands)
            String data = block.getId() + block.getParent() + block.getRound() + block.getCommands().toString();
            blockData = data.getBytes();
        } catch (Exception e) {
            return Collections.emptyList();
        }

        for (String voterId : voterIds) {
            try {
                // Get voter's private key (in real system, each node signs its own vote)
                // Here, we only have our own key, so simulate signature for self
                PrivateKey voterPrivKey = voterId.equals(id) ? privKey : null;
                if (voterPrivKey != null) {
                    SignatureEntry entry = CryptoUtils.createSignature(blockData, voterId, voterPrivKey);
                    signatures.add(entry);
                }
                // In a real system, you'd receive the signature from the voter in the vote message
            } catch (Exception e) {
                // Ignore failed signatures
            }
        }
        System.out.println("Collected " + signatures.size() + " signatures for proposal " + proposalId);
        return signatures;
    }

    // Utility: get highest prepareQC
    private QuorumCertificate getHighestPrepareQC() {
        return prepareQCs.values().stream()
            .max(Comparator.comparingInt(qc -> {
                Proposal p = proposals.get(qc.getBlockId());
                return p != null ? p.getRoundNumber() : 0;
            }))
            .orElse(null);
    }

    private void collectVote(String proposalId, String voterId, String value, int timeoutMs) throws Exception {
        votes.computeIfAbsent(proposalId, k -> Collections.synchronizedSet(new HashSet<>())).add(voterId);
        System.out.println("[LEADER] Collected vote from " + voterId + " for proposal " + proposalId + ". Total votes: " + votes.get(proposalId).size());
        
        votes.get(proposalId).add(voterId);
        System.out.println("[LEADER] Received number of votes for proposal " + proposalId + ": " + votes.get(proposalId).size());
    }

    // broadcast, sendTo, getLedger unchanged except ledger type
    private void broadcast(String msg, int timeoutMs) throws Exception {
        System.out.println("Broadcasting to all members: " + msg);
        for (String m : members) {
            sendTo(m, msg, timeoutMs);
        }
    }

    private void sendTo(String destId, String msg, int timeoutMs) throws Exception {
        String host = hosts.get(destId);
        Integer port = ports.get(destId);
        if (host == null || port == null) return;
        System.out.println("Sending to " + destId + ": " + msg);
        AuthenticatedPerfectLink.sendWithAck(host, port, msg, id, privKey, macKey, timeoutMs);
    }

    public List<Proposal> getLedger() { return Collections.unmodifiableList(ledger); }

    /**
     * Usage: mvn exec:java -Dexec.mainClass=pt.tecnico.depchain.hotstuff.HotStuffImpl -Dexec.args="<id>"
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: HotStuffImpl<id>");
            return;
        }
        String csvFile = "src/main/java/pt/tecnico/depchain/membership/membership.csv";
        Membership.loadCsvFile(csvFile);

        // print loaded members
        System.out.println("Loaded members:");
        for (String id : Membership.getPublicKeyIds()) {
            System.out.println("- " + id);  
        }
    }

    /**
     * Resolve parent round from proposal.parent using known blocks.
     * Returns:
     *  - 0 for root (no parent)
     *  - -1 if parent id is set but unknown
     */
    private static long getParentRound(Proposal proposal, Map<String, Block> blocksById) {
        String parentId = proposal != null ? proposal.getBlock().getParent() : null;
        if (parentId == null) {
            return 0L; // root
        }
        Block parentBlock = blocksById.get(parentId);
        return (parentBlock != null) ? parentBlock.getRound() : -1L;
    }

    /**
     * Lock changes after signing iff parentRound > currentLockRound.
     */
    public static boolean shouldUpdateLock(Proposal proposal, long currentLockRound, Map<String, Block> blocksById) {
        long parentRound = getParentRound(proposal, blocksById);
        return parentRound > currentLockRound;
    }

    /**
     * New lock round becomes parent round.
     */
    public static long updateLock(Proposal proposal, Map<String, Block> blocksById) {
        return getParentRound(proposal, blocksById);
    }
}