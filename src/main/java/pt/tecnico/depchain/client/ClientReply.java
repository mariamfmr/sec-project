package pt.tecnico.depchain.client;

import pt.tecnico.depchain.blockchain.TxResult;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;

/**
 * ClientReply represents a reply sent by a replica to the client in response to a command.
 */
public class ClientReply implements Serializable {
    
    private static final long serialVersionUID = 1L;
    private final String replicaId;
    private final String requestId;
    private final long view;
    private final boolean executed;
    private final String returnData;
    private final String opcode;
    private byte[] signature; 

    public ClientReply(String replicaId, String requestId, long view, TxResult result) {
        this.replicaId = replicaId;
        this.requestId = requestId;
        this.view = view;
        this.executed = result.getExecuted();
        this.returnData = result.getReturnData();
        this.opcode = result.getOpcode();   
    }

    public ClientReply(String replicaId, String requestId, long view, boolean executed, String returnData, String opcode) {
        this.replicaId = replicaId;
        this.requestId = requestId;
        this.view = view;
        this.executed = executed;
        this.returnData = returnData;
        this.opcode = opcode;
    }

    public byte[] signingBytes() {
        String s = replicaId + "|" + requestId + "|" + executed + "|" + view;
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public String getReplicaId() { return replicaId; }
    public String getRequestId() { return requestId; }
    public long getView() { return view; }
    public boolean isExecuted() { return executed; }
    public String getReturnData() { return returnData; }
    public String getOpcode() { return opcode; }
    public byte[] getSignature() { return signature; }
    public void setSignature(byte[] signature) { this.signature = signature; }

    @Override
    public String toString() {
        return "ClientReply{" +
                "replicaId='" + replicaId + '\'' +
                ", requestId='" + requestId + '\'' +
                ", executed=" + executed +
                ", returnData='" + returnData + '\'' +
                ", opcode='" + opcode + '\'' +
                '}';
    }
}