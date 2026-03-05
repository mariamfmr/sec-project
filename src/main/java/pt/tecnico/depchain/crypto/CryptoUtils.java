package pt.tecnico.depchain.crypto;

import pt.tecnico.depchain.hotstuff.QuorumCertificate;

import java.security.*;
import java.security.spec.*;
import java.security.spec.ECGenParameterSpec;
import javax.crypto.Mac;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.*;

public final class CryptoUtils {
    private CryptoUtils() {}

    public static KeyPair generateECKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair();
    }

    public static byte[] sign(byte[] data, PrivateKey sk) throws Exception {
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(sk);
        sig.update(data);
        return sig.sign();
    }

    public static boolean verify(byte[] data, byte[] signature, PublicKey pk) throws Exception {
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initVerify(pk);
        sig.update(data);
        return sig.verify(signature);
    }

    public static byte[] generateHmacKey() throws Exception {
        KeyGenerator kg = KeyGenerator.getInstance("HmacSHA256");
        SecretKey sk = kg.generateKey();
        return sk.getEncoded();
    }

    public static byte[] hmac(byte[] data, byte[] key) throws Exception {
        SecretKeySpec sk = new SecretKeySpec(key, "HmacSHA256");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(sk);
        return mac.doFinal(data);
    }

    public static PublicKey bytesToPublicKey(byte[] encoded) throws Exception {
        KeyFactory kf = KeyFactory.getInstance("EC");
        return kf.generatePublic(new X509EncodedKeySpec(encoded));
    }

    public static byte[] publicKeyToBytes(PublicKey pk) {
        return pk.getEncoded();
    }

    // ===============================================================
    // QUORUM CERTIFICATE (QC) METHODS - Normal Signatures Approach
    // ===============================================================

    /**
     * Compute SHA-256 hash of data
     * Used to hash blocks before signing
     */
    public static byte[] hash(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return digest.digest(data);
    }

    /**
     * Create a signature for a block as a replica
     * 
     * Example: Node2 signs block B1
     *   σ2 = Sign(SK2, hash(B1))
     * 
     * @param blockData The block data to sign
     * @param nodeId The ID of the signing node
     * @param privateKey The node's private key
     * @return A SignatureEntry containing nodeId and signature
     */
    public static SignatureEntry createSignature(byte[] blockData, String nodeId, PrivateKey privateKey) 
            throws Exception {
        byte[] blockHash = hash(blockData);
        byte[] signature = sign(blockHash, privateKey);
        return new SignatureEntry(nodeId, signature);
    }

    /**
     * Create a Quorum Certificate from collected signatures
     * 
     * Leader collects signatures from replicas and builds the QC:
     * QC(B1) = {
     *     (Node2, σ2),
     *     (Node3, σ3),
     *     (Node4, σ4)
     * }
     * 
     * @param blockData The block data that was signed
     * @param signatures List of signature entries from replicas
     * @return A QuorumCertificate containing the block hash and signatures
     */
    public static QuorumCertificate createQuorumCertificate(byte[] blockData, 
                                                             List<SignatureEntry> signatures) 
            throws Exception {
        byte[] blockHash = hash(blockData);
        return new QuorumCertificate(blockHash, signatures);
    }

    /**
     * Verify a Quorum Certificate
     * 
     * Verification process:
     * 1. Check that we have at least quorum (2f+1) signatures
     * 2. For each signature, verify:
     *    Verify(PK_i, hash(block), σ_i)
     * 
     * Example with N=4, f=1, quorum=3:
     *   Verify(PK2, hash(B1), σ2)
     *   Verify(PK3, hash(B1), σ3)
     *   Verify(PK4, hash(B1), σ4)
     * 
     * @param qc The Quorum Certificate to verify
     * @param blockData The original block data
     * @param publicKeys Map of nodeId to PublicKey
     * @param quorumSize Minimum number of valid signatures required (2f+1)
     * @return true if QC is valid (has quorum of valid signatures)
     */
    public static boolean verifyQuorumCertificate(QuorumCertificate qc, 
                                                   byte[] blockData,
                                                   Map<String, PublicKey> publicKeys, 
                                                   int quorumSize) 
            throws Exception {
        // Check if we have enough signatures
        if (qc.getSignatureCount() < quorumSize) {
            return false;
        }

        // Verify block hash matches
        byte[] expectedHash = hash(blockData);
        if (!Arrays.equals(expectedHash, qc.getBlockHash())) {
            return false;
        }

        // Count valid signatures
        int validSignatures = 0;
        Set<String> seenNodes = new HashSet<>();

        for (SignatureEntry entry : qc.getSignatures()) {
            String nodeId = entry.getNodeId();
            
            // Check for duplicate signatures from same node
            if (seenNodes.contains(nodeId)) {
                continue;
            }
            seenNodes.add(nodeId);

            // Get public key for this node
            PublicKey publicKey = publicKeys.get(nodeId);
            if (publicKey == null) {
                continue; // Unknown node
            }

            // Verify signature
            if (verify(qc.getBlockHash(), entry.getSignature(), publicKey)) {
                validSignatures++;
            }
        }

        // Check if we have quorum of valid signatures
        return validSignatures >= quorumSize;
    }

    /**
     * Verify a single signature entry from a QC
     * 
     * @param entry The signature entry to verify
     * @param blockHash The hash of the block
     * @param publicKey The public key of the signer
     * @return true if signature is valid
     */
    public static boolean verifySignatureEntry(SignatureEntry entry, 
                                                byte[] blockHash, 
                                                PublicKey publicKey) 
            throws Exception {
        return verify(blockHash, entry.getSignature(), publicKey);
    }

    public static int calculateQuorumSize(int n, int f) {
        return 2 * f + 1;
    }

}