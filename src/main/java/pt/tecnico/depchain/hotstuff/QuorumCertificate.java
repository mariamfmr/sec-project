package pt.tecnico.depchain.hotstuff;

import java.io.Serializable;
import java.util.Set;

/**
 * QC
 *  ├─ type        (which vote phase produced this QC)
 *  ├─ node        (the block the votes are for)
 *  ├─ viewNumber
 *  └─ combinedSignature  (one combined RSA threshold signature, or null for genesis)
 */
public class QuorumCertificate implements Serializable {
    private final String type;
    private final Node node;
    private final int viewNumber;
    private final byte[] combinedSignature; // single combined RSA threshold sig

    /** Constructor for a QC built from a set of votes (used by the leader after combining). */
    public QuorumCertificate(String type, Node node, int viewNumber, byte[] combinedSignature) {
        this.type = type;
        this.node = node;
        this.viewNumber = viewNumber;
        this.combinedSignature = combinedSignature;
    }

    /** Constructor for an empty genesis QC (no votes). */
    public QuorumCertificate(Set<MSG> ignored) {
        System.out.println("[QuorumCertificate] No votes provided, initializing empty QC.");
        this.type = null;
        this.node = null;
        this.combinedSignature = null;
        this.viewNumber = 0;
    }

    public String getType() { return type; }
    public Node getNode() { return node; }
    public int getViewNumber() { return viewNumber; }
    public String getNodeId() { return node != null ? node.getId() : "null"; }
    public byte[] getCombinedSignature() { return combinedSignature; }

    public boolean matchingQC(String type, int viewNumber) {
        return this.type != null && this.type.equals(type) && this.viewNumber == viewNumber;
    }

    @Override
    public String toString() {
        String sigHex = "null";
        if (combinedSignature != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(combinedSignature.length, 8); i++) {
                sb.append(String.format("%02x", combinedSignature[i]));
            }
            sigHex = sb + "... (" + combinedSignature.length + " bytes)";
        }
        return "QuorumCertificate{" +
                "type='" + type + '\'' +
                ", nodeId='" + getNodeId() + '\'' +
                ", viewNumber=" + viewNumber +
                ", combinedSignature=" + sigHex +
                '}';
    }
}
