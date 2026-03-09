package pt.tecnico.depchain.crypto;

import pt.tecnico.depchain.hotstuff.QuorumCertificate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.security.*;
import java.security.spec.*;

import javax.crypto.Mac;
import javax.crypto.KeyAgreement;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.*;

public final class CryptoUtils {
    private CryptoUtils() {}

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

    public static byte[] hash(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return digest.digest(data);
    }

    public static int calculateQuorumSize(int n, int f) {
        return 2 * f + 1;
    }

    public static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public static byte[] serializeObject(Object o) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bos)) {
            out.writeObject(o);
        }
        return bos.toByteArray();
    }

    public static Object deserialize(byte[] data, int len) throws IOException, ClassNotFoundException {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(data, 0, len))) {
            return in.readObject();
        }
    }
}