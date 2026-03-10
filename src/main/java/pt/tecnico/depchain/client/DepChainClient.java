package pt.tecnico.depchain.client;

import depchain.Message;
import java.io.Closeable;
import java.net.DatagramSocket;
import java.security.KeyPair;
import java.security.PublicKey;
import java.security.Signature;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.membership.Membership;
import pt.tecnico.depchain.network.AuthenticatedPerfectLink;

/**
 * DepChainClient is the main client class that allows users to send commands to the blockchain and receive replies.
 */
public class DepChainClient implements Closeable {
    private final String clientId;
    private final KeyPair keyPair;
    private final AuthenticatedPerfectLink apl;
    private final String selectedReplicaHost;
    private final int selectedReplicaPort;

    private static final String MEMBERSHIP_PATH = "src/main/java/pt/tecnico/depchain/membership/";

    public DepChainClient(String clientId, KeyPair keyPair) throws Exception {
        this.clientId = clientId;
        this.keyPair = keyPair;
        this.apl = AuthenticatedPerfectLink.createDefault();

        // Connect to one replica
        Membership.loadCsvFile(MEMBERSHIP_PATH + "membership.csv", false); 
        List<String> replicas = Membership.getReplicaMembersHosts().keySet().stream().toList();
        Random random = new Random();
        String selectedReplica = replicas.get(random.nextInt(replicas.size()));

        this.selectedReplicaHost = Membership.getHost(selectedReplica);
        this.selectedReplicaPort = Membership.getPort(selectedReplica);

        System.out.println("[CLIENT] Connected to replica: " + selectedReplica + " (" + selectedReplicaHost + ":" +
                           selectedReplicaPort + ")");
    }

    // Listen for replies from replicas in a separate thread
    public void listenForReplies() {
        new Thread(() -> {
            try (DatagramSocket socket = new DatagramSocket(Membership.getClientPort(clientId))) {
                while (true) {
                    Message msg = apl.aplReceive(socket, clientId, keyPair.getPrivate());
                    byte[] data = msg.getMsg().toByteArray();
                    ClientReply reply = (ClientReply)CryptoUtils.deserialize(data, data.length);
                    System.out.println("[CLIENT] Received reply: " + reply);
                    System.out.print("> ");
                }
            } catch (Exception e) {
                System.err.println("[CLIENT] Error receiving reply: " + e.getMessage());
            }
        }).start();
    }

    public String append(String command, long timeoutMs) throws Exception {
        // Create a request and sign it
        ClientRequest req = new ClientRequest(clientId, command);
        req.setSignature(CryptoUtils.sign(req.signingBytes(), keyPair.getPrivate()));

        byte[] payload = CryptoUtils.serializeObject(req);

        // Send the request to the selected replica using APL
        AuthenticatedPerfectLink.sendWithAck(selectedReplicaHost, selectedReplicaPort, payload, clientId,
                                             keyPair.getPrivate(), (int)timeoutMs);

        System.out.println("[CLIENT] Request sent to replica: " + selectedReplicaHost + ":" + selectedReplicaPort);
        return req.getRequestId();
    }

    @Override
    public void close() {}
}