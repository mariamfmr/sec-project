package pt.tecnico.depchain.crypto;

import pt.tecnico.depchain.hotstuff.QuorumCertificate;

import java.security.*;
import java.security.spec.*;
import java.security.spec.ECGenParameterSpec;
import javax.crypto.Mac;
import javax.crypto.KeyAgreement;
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

    /**
     * Performs ECDH key agreement with a peer's public key.
     *
     * @param myPrivateKey Our EC private key
     * @param peerPublicKey Peer's EC public key (same curve, secp256r1)
     * @return Raw shared secret bytes (32 bytes for P-256)
     */
    public static byte[] performECDH(PrivateKey myPrivateKey, PublicKey peerPublicKey) throws Exception {
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(myPrivateKey);
        ka.doPhase(peerPublicKey, true);
        return ka.generateSecret();
    }

    /**
     * Derives a 32-byte symmetric key from an ECDH shared secret using SHA-256.
     *
     * @param sharedSecret The raw ECDH shared secret
     * @return 32-byte key suitable for use with HMAC-SHA256
     */
    public static byte[] deriveSymmetricKey(byte[] sharedSecret) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return md.digest(sharedSecret);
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