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

    protected synchronized void trackReply(ClientReply reply) {
        String requestId = reply.getRequestId();
        replyCounts.put(requestId, replyCounts.getOrDefault(requestId, 0) + 1);
        repliesByRequest.computeIfAbsent(requestId, k -> new ArrayList<>()).add(reply);
        notifyAll();
    }

    private synchronized int getReplyCount(String requestId) {
        return replyCounts.getOrDefault(requestId, 0);
    }

    // Listen for replies from replicas in a separate thread
    public void listenForReplies() {
        new Thread(() -> {
            try (DatagramSocket socket = new DatagramSocket(Membership.getClientPort(clientId))) {
                while (true) {
                    Message msg = apl.aplReceive(socket, clientId, keyPair.getPrivate());
                    byte[] data = msg.getMsg().toByteArray();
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

    private boolean verifyReply(ClientReply reply) {
        try {
            PublicKey replicaKey = Membership.getPublicKey(reply.getReplicaId());
            if (replicaKey == null || reply.getSignature() == null) return false;

            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(replicaKey);
            verifier.update(reply.signingBytes());
            return verifier.verify(reply.getSignature());
        } catch (Exception e) {
            return false;
        }
    }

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

public ClientReply awaitReply(String requestId, long timeoutMs) throws Exception {
    long startTime = System.currentTimeMillis();
    synchronized (this) {
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            Map<String, Integer> replyCounts = countMatchingReplies(requestId);
            for (Map.Entry<String, Integer> entry : replyCounts.entrySet()) {
                // Handle null returnData as a valid value
                String returnData = entry.getKey();
                if (entry.getValue() >= getRequiredReplies()) {
                    // Find the matching reply and return it
                    for (ClientReply reply : repliesByRequest.get(requestId)) {
                        if ((returnData == null && reply.getReturnData() == null) ||
                            (returnData != null && returnData.equals(reply.getReturnData()))) {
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
    private Map<String, Integer> countMatchingReplies(String requestId) {
        Map<String, Integer> replyCounts = new HashMap<>();
        List<ClientReply> replies = repliesByRequest.get(requestId);
        if (replies != null) {
            for (ClientReply reply : replies) {
                if (reply.isExecuted()) { // TODO , necessary?
                    replyCounts.put(reply.getReturnData(), replyCounts.getOrDefault(reply.getReturnData(), 0) + 1);
                }
            }
        }
        return replyCounts;
    }

    private int getRequiredReplies() {
        int f = (Membership.getReplicaMembersPorts().size() - 1) / 3;
        return f + 1;
    }

    private ClientReply getBestReplyForRequest(String requestId) {
        List<ClientReply> replies = repliesByRequest.get(requestId);
        if (replies == null || replies.isEmpty()) {
            return null;
        }

        for (ClientReply reply : replies) {
            if (reply.isExecuted() && "RETURN".equals(reply.getOpcode()) && reply.getReturnData() != null) {
                return reply;
            }
        }

        for (ClientReply reply : replies) {
            if (reply.isExecuted() && "RETURN".equals(reply.getOpcode())) {
                return reply;
            }
        }

        return replies.get(0);
    }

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