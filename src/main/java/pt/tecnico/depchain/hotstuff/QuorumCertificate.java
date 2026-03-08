package pt.tecnico.depchain.hotstuff;

import java.io.Serializable;

import java.util.Collections;
import java.util.stream.Stream;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.nio.charset.StandardCharsets;


/**
 * QC
 *  ├─ blockId
 *  └─ signatures
 */
public class QuorumCertificate implements Serializable {
    private final String type;
    private final Node node;
    private final List<byte[]> signatures;
    private final int viewNumber;

    public QuorumCertificate(Set<MSG> votes) {
        if (votes == null || votes.isEmpty()) {
            System.out.println("[QuorumCertificate] No votes provided, initializing empty QC.");
            this.type = null;
            this.node = null;
            this.signatures = Collections.emptyList();
            this.viewNumber = 0;
        } else {
            this.type = votes.stream().findFirst().map(MSG::getType).orElse(null);
            this.node = votes.stream().findFirst().map(MSG::getNode).orElse(null);
            this.signatures = votes.stream()
                .map(MSG::getPartialSignature)
                .filter(sig -> sig != null)
                .collect(Collectors.toList());
            this.viewNumber = votes.stream().findFirst().map(MSG::getViewNumber).orElse(0);
        }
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

    public String getNodeId() {
        return node != null ? node.getId() : "null";
    }

    public List<byte[]> getSignatures() {
        return Collections.unmodifiableList(signatures);
    }

    public int getSignatureCount() {
        return signatures.size();
    }

    public boolean matchingQC(String type, int viewNumber) {
        return this.type.equals(type) && this.viewNumber == viewNumber;
    }

    @Override
    public String toString() {
        return "QuorumCertificate{" +
                "type='" + type + '\'' +
                ", nodeId='" + (node != null ? node.getId() : "null") + '\'' +
                ", viewNumber=" + viewNumber +
                ", signatures=" + (signatures != null ? signaturesToString() : "null") +
                '}';
    }

    private String signaturesToString() {
        StringBuilder sb = new StringBuilder();
        for (byte[] sig : signatures) {
            sb.append("[");
            for (byte b : sig) {
                sb.append(String.format("%02x", b));
            }
            sb.append("], ");
        }
        return sb.toString();
    }
}