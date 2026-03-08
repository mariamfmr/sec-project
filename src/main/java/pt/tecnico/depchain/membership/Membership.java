package pt.tecnico.depchain.membership;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;

import java.security.*;
import java.security.spec.*;
import java.security.cert.X509Certificate;

import pt.tecnico.depchain.crypto.CryptoUtils;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Base64;

// TODO: Generate the public keys and MAC keys for all nodes at startup and distribute them

public final class Membership {
    private static final Map<String, PublicKey> PUBLIC_KEYS = new ConcurrentHashMap<>();
    private static final Map<String, byte[]> MAC_KEYS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicLong> LAST_SEQS = new ConcurrentHashMap<>();
    private static final Map<String, String> HOSTS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> PORTS = new ConcurrentHashMap<>();
    // DH_MAC_KEYS[myId][peerId] = SHA-256(ECDH(myPriv, peerPub))
    private static final Map<String, Map<String, byte[]>> DH_MAC_KEYS = new ConcurrentHashMap<>();

    private final String id;
    private final PublicKey pk;
    private final byte[] macKey;
    private final String host;
    private final int port;

    private Membership(String id, PublicKey pk, byte[] macKey, String host, int port) {
        this.id = id;
        this.pk = pk;
        this.macKey = macKey;
        this.host = host;
        this.port = port;
    }

    public static Membership getMember(String id) {
        if (id == null) return null;
        PublicKey pk = PUBLIC_KEYS.get(id);
        byte[] mac = MAC_KEYS.get(id);
        String host = HOSTS.get(id);
        Integer port = PORTS.get(id);
        if (pk == null || mac == null || host == null || port == null) return null;
        return new Membership(id, pk, mac, host, port);
    }

    public static void register(String id, PublicKey pubKey, byte[] macKey, String host, int port) {
        if (id == null) return;
        if (pubKey != null) PUBLIC_KEYS.put(id, pubKey);
        if (macKey != null) MAC_KEYS.put(id, macKey);
        HOSTS.put(id, host);
        PORTS.put(id, port);
    }

    public static void storeKeyPair(String nodeId, KeyPair keyPair) throws Exception {
        PUBLIC_KEYS.put(nodeId, keyPair.getPublic());
        MAC_KEYS.put(nodeId, CryptoUtils.generateHmacKey()); // Generate a MAC key for the node
    }

    public static void loadCsvFile(String path) throws Exception {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] parts = line.split(",", -1);
                if (parts.length < 6) continue;
                String id = parts[0].trim();
                String b64Pub = parts[3].trim();
                String b64Priv = parts[4].trim(); 
                String b64Mac = parts[5].trim();
                byte[] pubBytes = Base64.getDecoder().decode(b64Pub);
                byte[] macBytes = Base64.getDecoder().decode(b64Mac);
                PublicKey pk = CryptoUtils.bytesToPublicKey(pubBytes);
                // PrivateKey sk = CryptoUtils.bytesToPrivateKey(Base64.getDecoder().decode(b64Priv));
                KeyPair keyPair = new KeyPair(pk, null);
                String host = parts[1].trim();
                int port = Integer.parseInt(parts[2].trim());
                register(id, keyPair.getPublic(), macBytes, host, port);
            }
        }
    }

    public static boolean isReplay(String senderId, long seq) {
        AtomicLong last = LAST_SEQS.computeIfAbsent(senderId, k -> new AtomicLong(0));
        long prev;
        do {
            prev = last.get();
            if (seq <= prev) return true;
        } while (!last.compareAndSet(prev, seq));
        return false;
    }
    
    public static Set<String> getPublicKeyIds() {
        return PUBLIC_KEYS.keySet();
    }

    public static PublicKey getPublicKey(String id) {
        return PUBLIC_KEYS.get(id);
    }

    public static byte[] getMacKey(String id) {
        return MAC_KEYS.get(id);
    }

    public static String getId(String host, int port) {
        for (String id : HOSTS.keySet()) {
            if (HOSTS.get(id).equals(host) && PORTS.get(id) == port) {
                return id;
            }
        }
        return null;
    }

    public static KeyPair getKeyPair(String id) {
        PublicKey pk = PUBLIC_KEYS.get(id);
        byte[] mac = MAC_KEYS.get(id);
        if (pk == null || mac == null) return null;
        return new KeyPair(pk, null); // private key is not stored in Membership
    }

    public static String getHost(String id) { return HOSTS.get(id); }
    
    public static Integer getPort(String id) { return PORTS.get(id); }

    public static Map<String, Integer> getMembersPorts() {
        return new HashMap<>(PORTS);
    }

    public static Map<String, String> getMembersHosts() {
        return new HashMap<>(HOSTS);
    }

    private static final Map<String, X509Certificate> CERTIFICATES = new ConcurrentHashMap<>();
    private static PublicKey caPublicKey;

    public static void registerCertificate(String nodeId, X509Certificate certificate) throws Exception {
        if (certificate == null) throw new IllegalArgumentException("Certificate cannot be null");
        certificate.checkValidity(); // Ensure the certificate is valid
        certificate.verify(caPublicKey); // Verify the certificate using the CA's public key
        CERTIFICATES.put(nodeId, certificate);
        PUBLIC_KEYS.put(nodeId, certificate.getPublicKey());
    }

    public static void setCAPublicKey(PublicKey publicKey) {
        caPublicKey = publicKey;
    }

    public static X509Certificate getCertificate(String nodeId) {
        return CERTIFICATES.get(nodeId);
    }

    /**
     * Eagerly derives and caches symmetric MAC keys for all known peers via ECDH.
     *
     * Call once at startup after membership is loaded.
     * The cache is keyed by (myId, peerId); ECDH symmetry means
     * getDHMacKey(A, B) == getDHMacKey(B, A) when both sides call this method.
     *
     * @param myId       This node's own membership ID
     * @param myPrivKey  This node's private key
     */
    public static void buildDHMacKeys(String myId, PrivateKey myPrivKey) throws Exception {
        System.out.println("Building DH MAC keys for " + myId);
        Map<String, byte[]> myKeys = DH_MAC_KEYS.computeIfAbsent(myId, k -> new ConcurrentHashMap<>());
        for (Map.Entry<String, PublicKey> entry : PUBLIC_KEYS.entrySet()) {
            String peerId = entry.getKey();
            if (peerId.equals(myId)) continue;
            byte[] secret = CryptoUtils.performECDH(myPrivKey, entry.getValue());
            myKeys.put(peerId, CryptoUtils.deriveSymmetricKey(secret));
            System.out.println("Derived DH MAC key for " + myId + " and " + peerId);
        }
    }

    /**
     * Returns the ECDH-derived symmetric MAC key for communicating with {@code peerId},
     * as seen from {@code myId}'s perspective.
     *
     * @return derived key bytes, or {@code null} if {@link #buildDHMacKeys} has not been called
     */
    public static byte[] getDHMacKey(String myId, String peerId) {
        Map<String, byte[]> myKeys = DH_MAC_KEYS.get(myId);
        if (myKeys == null) return null;
        return myKeys.get(peerId);
    }
}