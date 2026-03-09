package pt.tecnico.depchain.client;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

public class ClientRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String clientId;
    private final String requestId;
    private final String command;
    private final long timestamp;
    private byte[] signature; // signature over signingBytes()

    public ClientRequest(String clientId, String command) {
        this.clientId = clientId;
        this.command = command;
        this.requestId = UUID.randomUUID().toString();
        this.timestamp = System.currentTimeMillis();
    }

    public byte[] signingBytes() {
        String s = clientId + "|" + requestId + "|" + command + "|" + timestamp;
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public String getClientId() { return clientId; }
    public String getRequestId() { return requestId; }
    public String getCommand() { return command; }
    public long getTimestamp() { return timestamp; }
    public byte[] getSignature() { return signature; }
    public void setSignature(byte[] signature) { this.signature = signature; }

    @Override
    public String toString() {
        return "ClientRequest{" +
                "clientId='" + clientId + '\'' +
                ", requestId='" + requestId + '\'' +
                ", command='" + command + '\'' +
                ", timestamp=" + timestamp +
                ", signature=" + (signature == null ? "null" : Arrays.toString(Arrays.copyOf(signature, Math.min(8, signature.length)))) +
                '}';
    }
}