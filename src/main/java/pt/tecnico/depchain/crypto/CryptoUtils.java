package pt.tecnico.depchain.crypto;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.security.*;
import java.security.spec.*;
import javax.crypto.KeyAgreement;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * CryptoUtils represents a utility class for cryptographic operations.
 */
public final class CryptoUtils {
    private CryptoUtils() {}

    public static byte[] publicKeyToBytes(PublicKey pk) { return pk.getEncoded(); }

    // Signs the given data using the provided private key and ECDSA algorithm.
    public static byte[] sign(byte[] data, PrivateKey sk) throws Exception {
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(sk);
        sig.update(data);
        return sig.sign();
    }

    // Verifies the given signature for the data using the provided public key.
    public static boolean verify(byte[] data, byte[] signature, PublicKey pk) throws Exception {
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initVerify(pk);
        sig.update(data);
        return sig.verify(signature);
    }

    // Performs ECDH key agreement to generate a shared secret with a peer's public key.
    public static byte[] performECDH(PrivateKey myPrivateKey, PublicKey peerPublicKey) throws Exception {
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(myPrivateKey);
        ka.doPhase(peerPublicKey, true);
        return ka.generateSecret();
    }

    // Derives a 32-byte symmetric key from an ECDH shared secret using SHA-256.
    public static byte[] deriveSymmetricKey(byte[] sharedSecret) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return md.digest(sharedSecret);
    }

    // Generates a random HMAC key using the HmacSHA256 algorithm.
    public static byte[] generateHmacKey() throws Exception {
        KeyGenerator kg = KeyGenerator.getInstance("HmacSHA256");
        SecretKey sk = kg.generateKey();
        return sk.getEncoded();
    }

    // Computes the HMAC of the given data using the provided key and HmacSHA256 algorithm.
    public static byte[] hmac(byte[] data, byte[] key) throws Exception {
        SecretKeySpec sk = new SecretKeySpec(key, "HmacSHA256");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(sk);
        return mac.doFinal(data);
    }

    // Computes the SHA-256 hash of the given data.
    public static byte[] hash(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return digest.digest(data);
    }

    // Converts a byte array to a public key using the EC algorithm.
    public static PublicKey bytesToPublicKey(byte[] encoded) throws Exception {
        KeyFactory kf = KeyFactory.getInstance("EC");
        return kf.generatePublic(new X509EncodedKeySpec(encoded));
    }

    // Converts a byte array to its hexadecimal string representation.
    public static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    // Serializes an object into a byte array.
    public static byte[] serializeObject(Object o) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bos)) {
            out.writeObject(o);
        }
        return bos.toByteArray();
    }

    // Deserializes a byte array into an object, given its length.
    public static Object deserialize(byte[] data, int len) throws IOException, ClassNotFoundException {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(data, 0, len))) {
            return in.readObject();
        }
    }

    // Normalizes a hexadecimal string to ensure it has the "0x" prefix.
    public static String normalizeHex(String hex) {
        if (hex == null) {
            return null;  // Return null for invalid input
        }
        String trimmed = hex.trim();
        if (trimmed.isEmpty()) {
            return null;  // Return null for empty input
        }
        return (trimmed.startsWith("0x") || trimmed.startsWith("0X")) ? "0x" + trimmed.substring(2).toLowerCase()
                                                                      : "0x" + trimmed.toLowerCase();
    }
}