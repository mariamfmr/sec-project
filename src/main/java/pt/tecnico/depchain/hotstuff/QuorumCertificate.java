package pt.tecnico.depchain.hotstuff;

import java.util.Collections;
import java.util.stream.Stream;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;


/**
 * QC
 *  ├─ blockId
 *  └─ signatures
 */
public class QuorumCertificate {
    private final String type;
    private final Node node;
    private final List<String> signatures;
    private final int viewNumber;

    public QuorumCertificate( Set<MSG> votes) {
        this.type = votes.stream().findFirst().map(MSG::getType).orElse(null);
        this.node = votes.stream().findFirst().map(MSG::getNode).orElse(null);
        this.signatures = votes.stream()
            .map(MSG::getPartialSignature)
            .filter(sig -> sig != null)
            .collect(Collectors.toList());
        this.viewNumber = votes.stream().findFirst().map(MSG::getViewNumber).orElse(0);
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

    public List<String> getSignatures() {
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
                ", nodeId='" + getNodeId() + '\'' +
                ", viewNumber=" + viewNumber +
                ", signatures=" + signatures.stream()
                    .map(String::toString)
                    .collect(Collectors.joining(", ")) +
                '}';
    }
}