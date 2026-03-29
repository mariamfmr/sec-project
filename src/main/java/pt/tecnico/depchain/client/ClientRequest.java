package pt.tecnico.depchain.client;

import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.blockchain.Transaction;


import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

/**
 * ClientRequest represents a request sent by a client to the service, containing the client's command and metadata.
 */
public class ClientRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String clientId;
    private final String requestId;
    private final String command;
    private final long timestamp;
    private byte[] signature;

    // Constructs a new ClientRequest with the given client ID, command string, and automatically generated request ID and timestamp.
    public ClientRequest(String clientId, String command) {
        this.clientId = clientId;
        this.command = command;
        this.requestId = UUID.randomUUID().toString();
        this.timestamp = System.currentTimeMillis();
    }

    // Constructs a new ClientRequest with the given client ID, request ID, command string, and timestamp.
    public byte[] signingBytes() {
        String s = clientId + "|" + requestId + "|" + command + "|" + timestamp;
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public String getClientId() {
        return clientId;
    }

    public String getRequestId() {
        return requestId;
    }

    public String getCommand() {
        return command;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public byte[] getSignature() {
        return signature;
    }

    public void setSignature(byte[] signature) {
        this.signature = signature;
    }

    public static String encodeTransaction(Transaction transaction) throws Exception {
        byte[] serialized = CryptoUtils.serializeObject(transaction);
        String base64 = Base64.getEncoder().encodeToString(serialized);
        return "TX:" + base64;
    }

    public static Transaction decodeTransaction(String command) throws Exception {
        String[] parts = command.split(":", 2); // Split into type and Base64 data
        if (parts.length != 2) {
            throw new IllegalArgumentException("Invalid command format");
        }

        String type = parts[0];
        byte[] serialized = Base64.getDecoder().decode(parts[1]);

        if (!"TX".equals(type) && !"EXTERNAL".equals(type) && !"CONTRACT".equals(type)) {
            throw new IllegalArgumentException("Unknown transaction type: " + type);
        }

        Object decoded = CryptoUtils.deserialize(serialized, serialized.length);
        if (!(decoded instanceof Transaction transaction)) {
            throw new IllegalArgumentException("Decoded payload is not a Transaction");
        }
        return transaction;
    }

    @Override
    public String toString() {
        return "ClientRequest{"
            + "clientId='" + clientId + '\'' + ", requestId='" + requestId + '\'' + ", transaction='" + command + '\'' +
            ", timestamp=" + timestamp + ", signature=" +
            (signature == null ? "null" : Arrays.toString(Arrays.copyOf(signature, Math.min(8, signature.length)))) +
            '}';
    }
}