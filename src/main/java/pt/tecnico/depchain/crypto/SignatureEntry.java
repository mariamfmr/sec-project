package pt.tecnico.depchain.crypto;

import java.util.Arrays;


/**
 * SignatureEntry represents an individual node's signature on a block
 */
public class SignatureEntry {
    private final String nodeId;
    private final byte[] signature;

    public SignatureEntry(String nodeId, byte[] signature) {
        this.nodeId = nodeId;
        this.signature = signature;
    }

    public String getNodeId() {
        return nodeId;
    }

    public byte[] getSignature() {
        return signature;
    }

    @Override
    public String toString() {
        return "SignatureEntry{nodeId='" + nodeId + "', sig=" + 
                Arrays.toString(Arrays.copyOf(signature, Math.min(8, signature.length))) + "...}";
    }
}
