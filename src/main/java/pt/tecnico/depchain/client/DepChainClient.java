package pt.tecnico.depchain.client;

import depchain.Message;
import java.io.Closeable;
import java.net.DatagramSocket;
import java.security.KeyPair;
import java.security.PublicKey;
import java.security.Signature;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.evm.Transaction;
import pt.tecnico.depchain.membership.Membership;
import pt.tecnico.depchain.network.AuthenticatedPerfectLink;

/**
 * DepChainClient is the main client class that allows users to send commands to the blockchain and receive replies.
 */
public class DepChainClient implements Closeable {
    private static final String NONCE_QUERY_PREFIX = "READ_NONCE::";

    // ANSI colors for client log readability
    private static final String ANSI_RESET = "\u001B[0m";
    private static final String ANSI_CYAN = "\u001B[36m";
    private static final String ANSI_GREEN = "\u001B[32m";
    private static final String ANSI_RED = "\u001B[31m";

    private final String clientId;
    private final KeyPair keyPair;
    private final AuthenticatedPerfectLink apl;
    private final Map<String, Integer> replyCounts = new HashMap<>();
    private final Map<String, List<ClientReply>> repliesByRequest = new HashMap<>();

    private static final class ReplyFingerprint {
        private final long view;
        private final boolean executed;
        private final String opcode;
        private final String returnData;

        private ReplyFingerprint(long view, boolean executed, String opcode, String returnData) {
            this.view = view;
            this.executed = executed;
            this.opcode = opcode;
            this.returnData = returnData;
        }

        static ReplyFingerprint from(ClientReply reply) {
            return new ReplyFingerprint(reply.getView(), reply.isExecuted(), reply.getOpcode(), reply.getReturnData());
        }

        boolean matches(ClientReply reply) {
            return this.view == reply.getView()
                && this.executed == reply.isExecuted()
                && Objects.equals(this.opcode, reply.getOpcode())
                && Objects.equals(this.returnData, reply.getReturnData());
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ReplyFingerprint that)) return false;
            return view == that.view
                && executed == that.executed
                && Objects.equals(opcode, that.opcode)
                && Objects.equals(returnData, that.returnData);
        }

        @Override
        public int hashCode() {
            return Objects.hash(view, executed, opcode, returnData);
        }
    }

    private void cInfo(String scope, String msg) {
        System.out.println(ANSI_CYAN + "[CLIENT " + clientId + "][" + scope + "] " + msg + ANSI_RESET);
    }

    private void cSuccess(String scope, String msg) {
        System.out.println(ANSI_GREEN + "[CLIENT " + clientId + "][" + scope + "] " + msg + ANSI_RESET);
    }

    private void cError(String scope, String msg) {
        System.err.println(ANSI_RED + "[CLIENT " + clientId + "][" + scope + "] " + msg + ANSI_RESET);
    }

    public DepChainClient(String clientId, KeyPair keyPair) throws Exception {
        this.clientId = clientId;
        this.keyPair = keyPair;
        this.apl = AuthenticatedPerfectLink.createDefault();
    }

    // Tracks a received reply by updating the reply counts and storing the reply for the given request ID.
    protected synchronized void trackReply(ClientReply reply) {

        String requestId = reply.getRequestId();
        replyCounts.put(requestId, replyCounts.getOrDefault(requestId, 0) + 1);
        repliesByRequest.computeIfAbsent(requestId, k -> new ArrayList<>()).add(reply);
        notifyAll();
    }

    // Returns the count of replies received for the given request ID.
    private synchronized int getReplyCount(String requestId) {
        return replyCounts.getOrDefault(requestId, 0);
    }

    // Listen for replies from replicas in a separate thread
    public void listenForReplies() {
        new Thread(() -> {

            // Create a socket to listen for replies from replicas
            try (DatagramSocket socket = new DatagramSocket(Membership.getClientPort(clientId))) {
                while (true) {

                    // Receive a message from a replica using APL
                    Message msg = apl.aplReceive(socket, clientId, keyPair.getPrivate());
                    byte[] data = msg.getMsg().toByteArray();

                    // Deserialize the ClientReply from the received data
                    ClientReply reply = (ClientReply) CryptoUtils.deserialize(data, data.length);

                    // Verify the reply
                    if (verifyReply(reply)) {
                        cSuccess("REPLY", "Received valid reply: " + reply);
                        trackReply(reply);
                    } else {
                        cError("REPLY", "Received invalid reply: " + reply);
                    }
                }
            } catch (Exception e) {
                cError("REPLY", "Error receiving reply: " + e.getMessage());
            }
        }).start();
    }

    // Verifies the authenticity of a received ClientReply by checking its signature against the replica's public key.
    private boolean verifyReply(ClientReply reply) {
        try {
            // Get the public key of the replica that sent the reply
            PublicKey replicaKey = Membership.getPublicKey(reply.getReplicaId());
            if (replicaKey == null || reply.getSignature() == null) return false;

            // Verify the signature of the reply using the replica's public key
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(replicaKey);
            verifier.update(reply.signingBytes());

            return verifier.verify(reply.getSignature());
        } catch (Exception e) {
            return false;
        }
    }

    // Appends a command to the blockchain by sending a ClientRequest to all replicas and waiting for f + 1 matching replies.
    public String append(String command, long timeoutMs) throws Exception {

        // Create a request and sign it
        ClientRequest req = new ClientRequest(clientId, command);
        req.setSignature(CryptoUtils.sign(req.signingBytes(), keyPair.getPrivate()));

        byte[] payload = CryptoUtils.serializeObject(req);

        // Send the request to all replicas using APL
        for (String replicaId : Membership.getReplicaMembersPorts().keySet()) {
            String host = Membership.getHost(replicaId);
            int port = Membership.getPort(replicaId);

            try {
                AuthenticatedPerfectLink.sendWithAck(host, port, payload, clientId, keyPair.getPrivate(), (int) timeoutMs);
                cInfo("REQUEST", "Request sent to replica: " + host + ":" + port);
            } catch (Exception e) {
                cError("REQUEST", "Failed to send request to replica " + replicaId + ": " + e.getMessage());
            }
        }

        // Wait for f + 1 matching replies using awaitReply
        ClientReply reply = awaitReply(req.getRequestId(), timeoutMs);

        // Return the request ID if the request is committed
        cSuccess("REQUEST", "Received f + 1 matching replies. Request committed.");
        return req.getRequestId();
    }

// Waits for f + 1 matching replies for the given request ID within the specified timeout and returns one of the matching replies.
public ClientReply awaitReply(String requestId, long timeoutMs) throws Exception {

    long startTime = System.currentTimeMillis();

    synchronized (this) {

        while (System.currentTimeMillis() - startTime < timeoutMs) {

            // Count the number of matching replies for the request ID
            Map<ReplyFingerprint, Integer> replyCounts = countMatchingReplies(requestId);

            for (Map.Entry<ReplyFingerprint, Integer> entry : replyCounts.entrySet()) {

                ReplyFingerprint fingerprint = entry.getKey();

                if (entry.getValue() >= getRequiredReplies()) {

                    // Find the matching reply and return it
                    for (ClientReply reply : repliesByRequest.get(requestId)) {
                        if (fingerprint.matches(reply)) {
                            return reply;
                        }
                    }
                }
            }
            this.wait(100); // Wait for more replies
        }
    }
    throw new Exception("[CLIENT] Timeout waiting for f+1 matching replies for request " + requestId);
}
    // Counts the number of matching replies for a given request ID by grouping replies with the same result tuple.
    private Map<ReplyFingerprint, Integer> countMatchingReplies(String requestId) {
        Map<ReplyFingerprint, Integer> replyCounts = new HashMap<>();
        List<ClientReply> replies = repliesByRequest.get(requestId);
        if (replies != null) {
            for (ClientReply reply : replies) {
                ReplyFingerprint key = ReplyFingerprint.from(reply);
                replyCounts.put(key, replyCounts.getOrDefault(key, 0) + 1);
            }
        }
        return replyCounts;
    }

    // Calculates the number of matching replies required to consider a request as committed based on the number of replicas in the system.
    private int getRequiredReplies() {
        int f = (Membership.getReplicaMembersPorts().size() - 1) / 3;
        return f + 1;
    }

    // Retrieves the current nonce for a given address by sending a special command to the replicas and waiting for f + 1 replies.
    public long getNonce(String address) throws Exception {
        String requestId = append(NONCE_QUERY_PREFIX + address, 15_000);

        // Wait for f + 1 replies
        int f = (Membership.getReplicaMembersPorts().size() - 1) / 3;
        int requiredReplies = f + 1;
        int receivedReplies = 0;

        cInfo("NONCE", "Waiting for " + requiredReplies + " replies for nonce query. Request ID: " + requestId);

        long startTime = System.currentTimeMillis();
        synchronized (this) {
            while (receivedReplies < requiredReplies && System.currentTimeMillis() - startTime < 15_000) {
                this.wait(100); 
                receivedReplies = getReplyCount(requestId);
            }
        }

        if (receivedReplies < requiredReplies) {
            throw new Exception("[CLIENT] Timeout waiting for f + 1 replies for nonce query.");
        }

        // Retrieve the best reply after ensuring f + 1 replies
        ClientReply reply = awaitReply(requestId, 15_000);

        if (!reply.isExecuted() || !Transaction.RETURN.equals(reply.getOpcode()) || reply.getReturnData() == null) {
            throw new Exception("[CLIENT] Invalid nonce reply for address " + address);
        }

        return Long.parseLong(reply.getReturnData());
    }

    @Override
    public void close() {}
}