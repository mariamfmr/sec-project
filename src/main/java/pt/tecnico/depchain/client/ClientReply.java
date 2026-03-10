package pt.tecnico.depchain.client;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;

/**
 * ClientReply represents a reply sent by a replica to the client in response to a command.
 */
public class ClientReply implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String replicaId;
    private final String requestId;
    private final boolean executed;
    private final long view;
    private byte[] signature; 

    public ClientReply(String replicaId, String requestId, boolean executed, long view) {
        this.replicaId = replicaId;
        this.requestId = requestId;
        this.executed = executed;
        this.view = view;
    }

    public byte[] signingBytes() {
        String s = replicaId + "|" + requestId + "|" + executed + "|" + view;
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public String getReplicaId() { return replicaId; }
    public String getRequestId() { return requestId; }
    public boolean isExecuted() { return executed; }
    public long getView() { return view; }
    public byte[] getSignature() { return signature; }
    public void setSignature(byte[] signature) { this.signature = signature; }

    @Override
    public String toString() {
        return "ClientReply{"
            + "replicaId='" + replicaId + '\'' + ", requestId='" + requestId + '\'' + ", executed=" + executed +
            ", view=" + view + '}';
    }
}