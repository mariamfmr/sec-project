package pt.tecnico.depchain.hotstuff;

import java.util.Set;

/**
 * MSG
 *  ├─ block
 *  └─ QC
 */
public class MSG {
    private final String type;
    private final Node node;
    public final int viewNumber;
    public final QuorumCertificate justification;
    private String partialSignature;

    public MSG(String type, Node node, QuorumCertificate qc, int curRound) {
        this.type = type;
        this.node = node;
        this.viewNumber = curRound;
        this.justification = qc;
    }

    public String getType() {
        return type;
    }

    public Node getNode() {
        return node;
    }

    public int getViewNumber() {
        return viewNumber;
    }

    public void setPartialSignature(String partialSignature) {
        this.partialSignature = partialSignature;
    }

    public String getPartialSignature() {
        return partialSignature;
    }

    public QuorumCertificate getJustification() {
        return justification;
    }

    @Override
    public String toString() {
        return "MSG{" +
                "type='" + type + '\'' +
                ", nodeId='" + (node != null ? node.getId() : "null") + '\'' +
                ", viewNumber=" + viewNumber +
                ", justification=" + justification +
                ", partialSignature=" + (partialSignature != null ? partialSignature : "null") +
                '}';
    }
}