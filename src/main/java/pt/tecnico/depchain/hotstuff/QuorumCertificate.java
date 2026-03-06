package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.crypto.SignatureEntry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * QC
 *  ├─ blockId
 *  └─ signatures
 */
public class QuorumCertificate {
    private final String blockId;
    private final List<SignatureEntry> signatures;

    public QuorumCertificate(String blockId, List<SignatureEntry> signatures) {
        this.blockId = blockId;
        this.signatures = new ArrayList<>(signatures);
    }

    public String getBlockId() {
        return blockId;
    }

    public List<SignatureEntry> getSignatures() {
        return Collections.unmodifiableList(signatures);
    }

    public int getSignatureCount() {
        return signatures.size();
    }

    @Override
    public String toString() {
        return "QuorumCertificate{" +
                "blockId='" + blockId + '\'' +
                ", signatures=" + signatures.stream()
                    .map(SignatureEntry::toString)
                    .collect(Collectors.joining(", ")) +
                '}';
    }
}