package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.network.AuthenticatedPerfectLink;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.hotstuff.Proposal;
import pt.tecnico.depchain.membership.Membership;

import java.security.KeyPair;
import java.security.PrivateKey;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

// TO-DO do a wait until received quorum of votes instead of just counting them in collectVote, to avoid busy waiting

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
    private final AtomicInteger round = new AtomicInteger(0);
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
        return round.get() % n;
    }

    public String currentLeaderId() {
        return members.get(currentLeaderIndex());
    }

    public void propose(String value, int timeoutMs) throws Exception {
        long seq = System.currentTimeMillis(); // simple proposal id
        String proposalId = id + "-" + seq;

        String parentId = ledger.isEmpty() ? null : ledger.get(ledger.size() - 1).id;
        Block b = new Block(proposalId, parentId, Collections.singleton(value), round.get());
        Proposal p = new Proposal(b, null, id);

        proposals.put(proposalId, p);
        blocksById.put(proposalId, b);

        int leaderIdx = currentLeaderIndex();
        String leaderId = members.get(leaderIdx);
        String msg = "HS:PROPOSE:" + round.get() + ":" + proposalId + ":" + value;

        if (leaderId.equals(id)) {
            broadcast(msg, timeoutMs);
            collectVote(proposalId, id, value, timeoutMs);
        } else {
            sendTo(leaderId, msg, timeoutMs);
        }
    }

    // receive handlers - this should be run in a background thread by caller
    // Expect raw to be "senderId|HS:TYPE:round:proposalId[:value]"
    public void onReceive(String raw) throws Exception {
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
            case "PROPOSE": {
                String parentId = ledger.isEmpty() ? null : ledger.get(ledger.size() - 1).id;
                Block b = new Block(proposalId, parentId, Collections.singleton(value), r);
                Proposal p = new Proposal(b, null, members.get(r % n));

                proposals.put(proposalId, p);
                blocksById.put(proposalId, b);

                //  Only vote if canSign passes
                if (canSign(p, lockRound.get(), blocksById)) {
                    String voteMsg = "HS:VOTE:" + r + ":" + proposalId;
                    String leader = members.get(r % n);
                    sendTo(leader, voteMsg, 500);

                    // Update lock if safe
                    if (shouldUpdateLock(p, lockRound.get(), blocksById)) {
                        long newLock = updateLock(p, blocksById);
                        lockRound.set(newLock);
                        System.out.println("[" + id + "] Lock advanced to round " + newLock);
                    }
                } else {
                    System.out.println("[" + id + "] Rejected proposal " + proposalId + 
                                     " (parentRound < lockRound=" + lockRound.get() + ")");
                }
                break;
            }
            case "VOTE":
                collectVote(proposalId, sender, value, 500);
                break;

            case "DECIDE": {
                Proposal decided = proposals.get(proposalId);
                if (decided != null) {
                    ledger.add(decided);
                } else {
                    String parentId = ledger.isEmpty() ? null : ledger.get(ledger.size() - 1).id;
                    Block b = new Block(proposalId, parentId, Collections.singleton(value), r);
                    Proposal p = new Proposal(b, null, "unknown");
                    ledger.add(p);
                    proposals.put(proposalId, p);
                    blocksById.put(proposalId, b);
                }
                round.incrementAndGet();
                break;
            }
            default:
                break;
        }
    }

    private void collectVote(String proposalId, String voterId, String value, int timeoutMs) throws Exception {
        votes.computeIfAbsent(proposalId, k -> Collections.synchronizedSet(new HashSet<>())).add(voterId);

        Set<String> vs = votes.get(proposalId);
        int quorum = 2 * f + 1;
        if (vs.size() >= quorum) {
            Proposal existing = proposals.get(proposalId);
            if (existing != null) {
                QuorumCertificate qc = new QuorumCertificate(proposalId, Collections.emptyList());
                Proposal withQc = new Proposal(existing.getBlock(), qc, existing.getLeaderId());
                proposals.put(proposalId, withQc);
            }

            String decide = "HS:DECIDE:" + round.get() + ":" + proposalId + ":" + value;
            broadcast(decide, timeoutMs);

            Proposal p = proposals.get(proposalId);
            if (p != null) {
                ledger.add(p);
            } else {
                String parentId = ledger.isEmpty() ? null : ledger.get(ledger.size() - 1).id;
                Block b = new Block(proposalId, parentId, Collections.singleton(value), round.get());
                ledger.add(new Proposal(b, null, id));
                blocksById.put(proposalId, b);
            }

            round.incrementAndGet();
            votes.remove(proposalId);
        }
    }

    // broadcast, sendTo, getLedger unchanged except ledger type
    private void broadcast(String msg, int timeoutMs) throws Exception {
        for (String m : members) {
            sendTo(m, msg, timeoutMs);
        }
    }

    private void sendTo(String destId, String msg, int timeoutMs) throws Exception {
        String host = hosts.get(destId);
        Integer port = ports.get(destId);
        if (host == null || port == null) return;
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
        String parentId = proposal != null ? proposal.getParent() : null;
        if (parentId == null) {
            return 0L; // root
        }
        Block parentBlock = blocksById.get(parentId);
        return (parentBlock != null) ? parentBlock.getRound() : -1L;
    }

    /**
     * Check if a new proposal can pass lock rule:
     * bNew.parentRound >= lockRound
     */
    public static boolean canSign(Proposal proposal, long lockRound, Map<String, Block> blocksById) {
        return canLock(proposal, lockRound, blocksById);
    }

    /**
     * Check if a new proposal can pass lock rule:
     * bNew.parentRound >= lockRound
     */
    public static boolean canLock(Proposal newProposal, long lockRound, Map<String, Block> blocksById) {
        long parentRound = getParentRound(newProposal, blocksById);
        return parentRound >= lockRound;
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