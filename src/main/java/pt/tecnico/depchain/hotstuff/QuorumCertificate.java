package pt.tecnico.depchain.hotstuff;

import pt.tecnico.depchain.crypto.*;

import java.util.*;
import java.util.stream.Collectors;

/**
 * QuorumCertificate (QC) - Contains a set of signatures from replicas
 * This replaces threshold signatures with a collection of individual signatures
 * 
 * Example structure:
 * {
 *   "block_hash": "abc123",
 *   "signatures": [
 *     {"node": "N2", "sig": "..."},
 *     {"node": "N3", "sig": "..."},
 *     {"node": "N4", "sig": "..."}
 *   ]
 * }
 */
public class QuorumCertificate {
    private final byte[] blockHash;
    private final List<SignatureEntry> signatures;

    public QuorumCertificate(byte[] blockHash, List<SignatureEntry> signatures) {
        this.blockHash = blockHash;
        this.signatures = new ArrayList<>(signatures);
    }

    public byte[] getBlockHash() {
        return blockHash;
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
                "blockHash=" + Arrays.toString(Arrays.copyOf(blockHash, Math.min(8, blockHash.length))) +
                ", signatures=" + signatures.stream()
                    .map(SignatureEntry::toString)
                    .collect(Collectors.joining(", ")) +
                '}';
    }
}

