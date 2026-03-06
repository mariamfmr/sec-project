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

    public static byte[] hash(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return digest.digest(data);
    }

    public static byte[] createSignature(byte[] blockData, String nodeId, PrivateKey privateKey) 
            throws Exception {
        byte[] blockHash = hash(blockData);
        byte[] signature = sign(blockHash, privateKey);
        return signature;
    }

    public static int calculateQuorumSize(int n, int f) {
        return 2 * f + 1;
    }

}