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

/*
  - leader rotation round-robin
  - propose -> replicas send VOTE to leader
  - leader collects quorum (2f+1) -> broadcasts DECIDE
  - each node appends decided Proposal to ledger
*/
public class HotStuffImpl {

    private final List<Proposal> ledger = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Proposal> proposals = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> votes = new ConcurrentHashMap<>();
    private final AtomicInteger round = new AtomicInteger(0);
    private final String id;
    private final PrivateKey privKey;
    private final KeyPair keyPair;
    private final byte[] macKey;
    private final List<String> members;
    private final Map<String, String> hosts;
    private final Map<String, Integer> ports;
    private final int n;
    private final int f;

    public HotStuffImpl(String id, KeyPair keyPair) {
        this.id = id;
        this.privKey = keyPair.getPrivate();
        this.keyPair = keyPair;
        try {
            this.macKey = CryptoUtils.generateHmacKey(); // testing only
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        // load members from Membership
        this.members = new ArrayList<>(Membership.getMembersPorts().keySet());
        Collections.sort(this.members); // deterministic order
        this.ports = Membership.getMembersPorts();
        this.hosts = Membership.getMembersHosts();
        this.n = members.size();
        this.f = (n - 1) / 3;
    }

    private int currentLeaderIndex() {
        return round.get() % n;
    }

    private String currentLeaderId() {
        return members.get(currentLeaderIndex());
    }

    public void propose(String value, int timeoutMs) throws Exception {
        long seq = System.currentTimeMillis(); // simple proposal id
        String proposalId = id + "-" + seq;

        Proposal p = new Proposal(proposalId, Collections.singleton(value), id, null, round.get(), "");
        proposals.put(proposalId, p);

        int leaderIdx = currentLeaderIndex();
        String leaderId = members.get(leaderIdx);
        String msg = "HS:PROPOSE:" + round.get() + ":" + proposalId + ":" + value;

        if (leaderId.equals(id)) {
            // act as leader: broadcast propose to all replicas (including self)
            broadcast(msg, timeoutMs);
            // leader also counts its implicit vote
            collectVote(proposalId, id, value, timeoutMs);
        } else {
            // send to leader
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
                // store proposal locally
                Proposal p = new Proposal(proposalId, Collections.singleton(value), members.get(r % n), null, r, "");
                proposals.put(proposalId, p);
                // send VOTE back to leader
                String voteMsg = "HS:VOTE:" + r + ":" + proposalId;
                String leader = members.get(r % n);
                sendTo(leader, voteMsg, 500);
                break;
            }
            case "VOTE":
                // treat as leader: collect vote
                collectVote(proposalId, sender, value, 500);
                break;
            case "DECIDE": {
                // append Proposal to ledger
                Proposal decided = proposals.get(proposalId);
                if (decided != null) {
                    ledger.add(decided);
                } else {
                    // fallback: create minimal Proposal from message value
                    Proposal p = new Proposal(proposalId, Collections.singleton(value), "unknown", null, r, "");
                    ledger.add(p);
                    proposals.put(proposalId, p);
                }
                // advance round on decide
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
            // form QC and broadcast DECIDE
            String decide = "HS:DECIDE:" + round.get() + ":" + proposalId + ":" + value;
            broadcast(decide, timeoutMs);
            // append locally as leader: use stored Proposal if present
            Proposal p = proposals.get(proposalId);
            if (p != null) ledger.add(p);
            else ledger.add(new Proposal(proposalId, Collections.singleton(value), id, null, round.get(), ""));
            // advance round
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

        // Run hotstuff for id provided
        String id = args[0];
        Membership member = Membership.getMember(id);
        if (member == null) {
            System.err.println("Unknown member id: " + id);
            return;
        }

    }
}