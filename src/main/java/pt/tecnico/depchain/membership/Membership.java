package pt.tecnico.depchain.membership;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import java.util.Collections;

import java.security.*;

import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.crypto.ThresholdCrypto;
import threshsig.GroupKey;
import threshsig.KeyShare;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.FileInputStream;
import java.io.IOException;

// TODO: Generate the public keys and MAC keys for all replicas at startup and distribute them

public final class Membership {
    private static final Map<String, PublicKey> PUBLIC_KEYS = new ConcurrentHashMap<>();
    private static final Map<String, PrivateKey> PRIVATE_KEYS = new ConcurrentHashMap<>(); // TODO
    private static final Map<String, AtomicLong> LAST_SEQS = new ConcurrentHashMap<>();
    private static final Map<String, String> HOSTS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> PORTS = new ConcurrentHashMap<>();
    private static final Map<String, String> CLIENTHOSTS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> CLIENTPORTS = new ConcurrentHashMap<>();
    // DH_MAC_KEYS[myId][peerId] = SHA-256(ECDH(myPriv, peerPub))
    private static final Map<String, Map<String, byte[]>> DH_MAC_KEYS = new ConcurrentHashMap<>();

    // Threshold RSA keys
    private static GroupKey THRESHOLD_GROUP_KEY = null;
    private static final Map<String, KeyShare> THRESHOLD_KEY_SHARES = new ConcurrentHashMap<>();

    private final String id;
    private final PublicKey pk;
    private final String host;
    private final int port;

    private Membership(String id, PublicKey pk, String host, int port) {
        this.id = id;
        this.pk = pk;
        this.host = host;
        this.port = port;
    }

    public static void register(String id, String host, int port) {
        if (id == null) return;
        HOSTS.put(id, host);
        PORTS.put(id, port);
    }

    public static void registerClient(String id, String host, int port) {
        if (id == null) return;
        CLIENTHOSTS.put(id, host);
        CLIENTPORTS.put(id, port);
    }

    public static void loadKeyStore(String keyStorePath, String keyStorePassword) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("JKS");
        try (FileInputStream fis = new FileInputStream(keyStorePath)) {
            keyStore.load(fis, keyStorePassword.toCharArray());
        }

        // Iterate through all entries in the KeyStore
        for (String alias : Collections.list(keyStore.aliases())) {
            if (keyStore.isKeyEntry(alias)) {
                // Load private key and public key
                PrivateKey privateKey = (PrivateKey) keyStore.getKey(alias, keyStorePassword.toCharArray());
                PublicKey publicKey = keyStore.getCertificate(alias).getPublicKey();

                // Store keys in the maps
                PRIVATE_KEYS.put(alias, privateKey);
                PUBLIC_KEYS.put(alias, publicKey);

                System.out.println("Loaded private and public keys for " + alias);
            }
        }
    }

    public static void loadCsvFile(String path, boolean isClient) throws Exception {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] parts = line.split(",", -1);
                if (parts.length < 3) continue;
                String id = parts[0].trim();
                String host = parts[1].trim();
                int port = Integer.parseInt(parts[2].trim());
                if (isClient) {
                    registerClient(id, host, port);
                } else {
                    register(id, host, port);
                }
                
            }
        }
    }

    public static PrivateKey getPrivateKey(String replicaId) {
        return PRIVATE_KEYS.get(replicaId);
    }

    public static boolean isReplay(String receiverId, String senderId, long seq) {
        String key = receiverId + "|" + senderId;
        AtomicLong last = LAST_SEQS.computeIfAbsent(key, k -> new AtomicLong(0));
        long prev;
        do {
            prev = last.get();
            if (seq <= prev) {
                System.err.println("[LAST_SEQS] REPLAY sender=" + senderId
                        + " seq=" + seq + " watermark=" + prev
                        + " thread=" + Thread.currentThread().getName());
                return true;
            }
        } while (!last.compareAndSet(prev, seq));
        System.out.println("[LAST_SEQS] ACCEPT sender=" + senderId
                + " seq=" + seq + " (prev=" + prev + ")"
                + " thread=" + Thread.currentThread().getName());
        return false;
    }
    
    public static Set<String> getPublicKeyIds() {
        return PUBLIC_KEYS.keySet();
    }

    public static PublicKey getPublicKey(String id) {
        return PUBLIC_KEYS.get(id);
    }

    public static String getId(String host, int port) {
        for (String id : HOSTS.keySet()) {
            if (HOSTS.get(id).equals(host) && PORTS.get(id) == port) {
                return id;
            }
        }
        for (String id : CLIENTHOSTS.keySet()) {
            if (CLIENTHOSTS.get(id).equals(host) && CLIENTPORTS.get(id) == port) {
                return id;
            }
        }
        return null;
    }

    public static KeyPair getKeyPair(String id) {
        PublicKey pk = PUBLIC_KEYS.get(id);
        if (pk == null) return null;
        return new KeyPair(pk, null); // private key is not stored in Membership
    }

    public static String getHost(String id) { return HOSTS.get(id); }

    public static String getClientHost(String id) { return CLIENTHOSTS.get(id); }
    
    public static Integer getPort(String id) { return PORTS.get(id); }

    public static Integer getClientPort(String id) { return CLIENTPORTS.get(id); }

    public static Map<String, Integer> getReplicaMembersPorts() {
        return new HashMap<>(PORTS);
    }

    public static Map<String, String> getReplicaMembersHosts() {
        return new HashMap<>(HOSTS);
    }

    public static Map<String, Integer> getClientMembersPorts() {
        return new HashMap<>(CLIENTPORTS);
    }

    public static Map<String, String> getClientMembersHosts() {
        return new HashMap<>(CLIENTHOSTS);
    }

    /**
     * Eagerly derives and caches symmetric MAC keys for all known peers via ECDH.
     *
     * Call once at startup after membership is loaded.
     * The cache is keyed by (myId, peerId); ECDH symmetry means
     * getDHMacKey(A, B) == getDHMacKey(B, A) when both sides call this method.
     *
     * @param myId       This replica's own membership ID
     * @param myPrivKey  This replica's private key
     */
    public static void buildDHMacKeys(String myId, PrivateKey myPrivKey) throws Exception {
        System.out.println("Building DH MAC keys for " + myId);
        Map<String, byte[]> myKeys = DH_MAC_KEYS.computeIfAbsent(myId, k -> new ConcurrentHashMap<>());
        for (Map.Entry<String, PublicKey> entry : PUBLIC_KEYS.entrySet()) {
            String peerId = entry.getKey();
            PublicKey peerPublicKey = entry.getValue();
            
            // Generate DH MAC key for self
            if (peerId.equals(myId)) {
                byte[] selfKey = CryptoUtils.deriveSymmetricKey(CryptoUtils.performECDH(myPrivKey, peerPublicKey));
                myKeys.put(myId, selfKey);
                System.out.println("Derived DH MAC key for " + myId + " and itself");
                continue;
            }

            byte[] secret = CryptoUtils.performECDH(myPrivKey, entry.getValue());
            myKeys.put(peerId, CryptoUtils.deriveSymmetricKey(secret));
            System.out.println("Derived DH MAC key for " + myId + " and " + peerId);
        }
    }

    public static void buildDHClientKeys(String clientId, PrivateKey clientPrivKey) throws Exception {
        System.out.println("Building DH MAC keys for client " + clientId);
        Map<String, byte[]> clientKeys = DH_MAC_KEYS.computeIfAbsent(clientId, k -> new ConcurrentHashMap<>());

        // Iterate only over replica public keys
        for (Map.Entry<String, PublicKey> entry : PUBLIC_KEYS.entrySet()) {
            String replicaId = entry.getKey();
            System.out.println("Processing replica " + replicaId + " for client " + clientId);

            // Skip client keys (only process replica keys)
            if (!HOSTS.containsKey(replicaId)) {
                continue; // Skip non-replica entries
            }

            PublicKey replicaPublicKey = entry.getValue();

            // Generate DH MAC key for client-replica communication
            byte[] secret = CryptoUtils.performECDH(clientPrivKey, replicaPublicKey);
            byte[] derivedKey = CryptoUtils.deriveSymmetricKey(secret);
            clientKeys.put(replicaId, derivedKey);

            System.out.println("Derived DH MAC key for client " + clientId + " and replica " + replicaId);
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

    // -------------------------------------------------------------------------
    // Threshold RSA key management
    // -------------------------------------------------------------------------

    /**
     * Load the shared RSA group (public) key from disk.
     */
    public static void loadThresholdGroupKey(String path) throws IOException {
        THRESHOLD_GROUP_KEY = ThresholdCrypto.loadGroupKey(path);
    }

    /**
     * Load this replica's RSA private key share from disk.
     */
    public static void loadThresholdKeyShare(String replicaId, String path) throws IOException {
        if (THRESHOLD_GROUP_KEY == null)
            throw new IOException("loadThresholdGroupKey must be called before loadThresholdKeyShare");
        THRESHOLD_KEY_SHARES.put(replicaId, ThresholdCrypto.loadKeyShare(path, THRESHOLD_GROUP_KEY));
    }

    public static GroupKey getThresholdGroupKey() {
        return THRESHOLD_GROUP_KEY;
    }

    public static KeyShare getThresholdKeyShare(String replicaId) {
        return THRESHOLD_KEY_SHARES.get(replicaId);
    }
}