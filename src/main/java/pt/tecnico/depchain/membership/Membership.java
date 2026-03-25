package pt.tecnico.depchain.membership;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.security.*;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.web3j.crypto.Hash;
import pt.tecnico.depchain.crypto.CryptoUtils;
import pt.tecnico.depchain.crypto.ThresholdCrypto;
import threshsig.GroupKey;
import threshsig.KeyShare;

/**
 * Membership manages the configuration and cryptographic keys of replicas and clients
 * in the HotStuff protocol, including key pairs, network details, and
 * threshold cryptography setup.
 */
public final class Membership {
    // Keypairs
    private static final Map<String, PublicKey> PUBLIC_KEYS = new ConcurrentHashMap<>();
    private static final Map<String, PrivateKey> PRIVATE_KEYS = new ConcurrentHashMap<>(); 

    // Replica config
    private static final Map<String, String> HOSTS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> PORTS = new ConcurrentHashMap<>();

    // Client config
    private static final Map<String, String> CLIENTHOSTS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> CLIENTPORTS = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, byte[]>> DH_MAC_KEYS = new ConcurrentHashMap<>();

    // Threshold RSA keys
    private static GroupKey THRESHOLD_GROUP_KEY = null;
    private static final Map<String, KeyShare> THRESHOLD_KEY_SHARES = new ConcurrentHashMap<>();

    // Blockchain Addresses
    private static final Map<String, String> ADDRESSMAP = new ConcurrentHashMap<>();

    // Registers replica 
    public static void register(String id, String host, int port, String selfAddress) {
        if (id == null) return;
        HOSTS.put(id, host);
        PORTS.put(id, port);
        ADDRESSMAP.put(id, selfAddress);
    }

    // Registers client 
    public static void registerClient(String id, String host, int port, String selfAddress) {
        if (id == null) return;
        CLIENTHOSTS.put(id, host);
        CLIENTPORTS.put(id, port);
        ADDRESSMAP.put(id, selfAddress);
    }

    // Loads keypairs from Java Keystore file
    public static void loadKeyStore(String keyStorePath, String keyStorePassword) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("JKS");
        try (FileInputStream fis = new FileInputStream(keyStorePath)) {
            keyStore.load(fis, keyStorePassword.toCharArray());
        }

        // Iterate through all entries in the KeyStore
        for (String alias : Collections.list(keyStore.aliases())) {
            if (keyStore.isKeyEntry(alias)) {
                // Load private key and public key
                PrivateKey privateKey = (PrivateKey)keyStore.getKey(alias, keyStorePassword.toCharArray());
                PublicKey publicKey = keyStore.getCertificate(alias).getPublicKey();

                // Store keys in the maps
                PRIVATE_KEYS.put(alias, privateKey);
                PUBLIC_KEYS.put(alias, publicKey);

                System.out.println("Loaded private and public keys for " + alias);
            }
        }
    }

    // Load clients/replicas configuration from CSV file
    public static void loadCsvFile(String path, boolean isClient) throws Exception {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] parts = line.split(",", -1);
                if (parts.length < 4) continue;
                String id = parts[0].trim();
                String host = parts[1].trim();
                int port = Integer.parseInt(parts[2].trim());
                String selfAddress = parts[3].trim();
                if (isClient) {
                    registerClient(id, host, port, selfAddress);
                } else {
                    register(id, host, port, selfAddress);
                }
            }
        }
    }

    public static PrivateKey getPrivateKey(String replicaId) { return PRIVATE_KEYS.get(replicaId); }

    public static PublicKey getPublicKey(String id) { return PUBLIC_KEYS.get(id); }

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

    public static String getHost(String id) { return HOSTS.get(id); }

    public static String getClientHost(String id) { return CLIENTHOSTS.get(id); }

    public static Integer getPort(String id) { return PORTS.get(id); }

    public static Integer getClientPort(String id) { return CLIENTPORTS.get(id); }

    public static Map<String, Integer> getReplicaMembersPorts() { return new HashMap<>(PORTS); }

    public static Map<String, String> getReplicaMembersHosts() { return new HashMap<>(HOSTS); }

    public static Map<String, Integer> getClientMembersPorts() { return new HashMap<>(CLIENTPORTS); }

    public static Map<String, String> getClientMembersHosts() { return new HashMap<>(CLIENTHOSTS); }

    public static String getAddress(String id) { return getCanonicalAddress(id); }

    public static String getCanonicalAddress(String id) {
        PublicKey publicKey = PUBLIC_KEYS.get(id);
        if (publicKey == null) {
            return normalizeAddress(ADDRESSMAP.get(id));
        }
        return deriveAddressFromPublicKey(publicKey);
    }

    public static String deriveAddressFromPublicKey(PublicKey publicKey) {
        if (publicKey == null) {
            throw new IllegalArgumentException("Public key cannot be null");
        }

        byte[] encoded = CryptoUtils.publicKeyToBytes(publicKey);
        byte[] hash = Hash.sha3(encoded);
        if (hash.length < 20) {
            throw new IllegalStateException("Unexpected hash length for public key address derivation");
        }

        StringBuilder address = new StringBuilder("0x");
        for (int i = hash.length - 20; i < hash.length; i++) {
            address.append(String.format("%02x", hash[i]));
        }
        System.out.println("Derived address " + address + " from public key for id " + getIdFromPublicKey(publicKey));
        return address.toString();
    }

    public static String getIdFromPublicKey(PublicKey publicKey) {
        for (Map.Entry<String, PublicKey> entry : PUBLIC_KEYS.entrySet()) {
            if (entry.getValue().equals(publicKey)) {
                return entry.getKey();
            }
        }
        return null;
    }

    public static String getIdFromAddress(String address) {
        String normalized = normalizeAddress(address);
        if (normalized == null) {
            return null;
        }

        for (String id : PUBLIC_KEYS.keySet()) {
            String canonical = getCanonicalAddress(id);
            if (canonical != null && canonical.equals(normalized)) {
                return id;
            }
        }

        for (Map.Entry<String, String> entry : ADDRESSMAP.entrySet()) {
            String configured = normalizeAddress(entry.getValue());
            if (configured != null && configured.equals(normalized)) {
                return entry.getKey();
            }
        }
        return null;
    }

    public static boolean isAddressOwnedById(String id, String address) {
        if (id == null || address == null) {
            return false;
        }

        String normalized = normalizeAddress(address);
        String canonical = getCanonicalAddress(id);
        if (canonical != null && canonical.equals(normalized)) {
            return true;
        }

        String configured = normalizeAddress(ADDRESSMAP.get(id));
        return configured != null && configured.equals(normalized);
    }

    public static String getClientIdFromAddress(String address) {
        String id = getIdFromAddress(address);
        if (id == null) {
            return null;
        }
        return CLIENTHOSTS.containsKey(id) ? id : null;
    }

    private static String normalizeAddress(String address) {
        if (address == null) {
            return null;
        }
        String trimmed = address.trim();
        if (trimmed.isEmpty()) {
            return null;
        }

        if (trimmed.startsWith("0x") || trimmed.startsWith("0X")) {
            return "0x" + trimmed.substring(2).toLowerCase();
        }
        return "0x" + trimmed.toLowerCase();
    }

    // Builds and stores symmetric DH MAC keys for all known peers using ECDH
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

    // Builds and stores symmetric DH MAC keys for client-replica communication using ECDH
    public static void buildDHClientKeys(String clientId, PrivateKey clientPrivKey) throws Exception {
        System.out.println("Building DH MAC keys for client " + clientId);
        Map<String, byte[]> clientKeys = DH_MAC_KEYS.computeIfAbsent(clientId, k -> new ConcurrentHashMap<>());

        // Iterate only over replica public keys
        for (Map.Entry<String, PublicKey> entry : PUBLIC_KEYS.entrySet()) {
            String replicaId = entry.getKey();
            System.out.println("Processing replica " + replicaId + " for client " + clientId);

            // Skip non-replica entries
            if (!HOSTS.containsKey(replicaId)) {
                continue;  
            }

            PublicKey replicaPublicKey = entry.getValue();

            // Generate DH MAC key for client-replica communication
            byte[] secret = CryptoUtils.performECDH(clientPrivKey, replicaPublicKey);
            byte[] derivedKey = CryptoUtils.deriveSymmetricKey(secret);
            clientKeys.put(replicaId, derivedKey);

            System.out.println("Derived DH MAC key for client " + clientId + " and replica " + replicaId);
        }
    }

    // Retrieves the ECDH-derived symmetric MAC key for communication between two IDs
    public static byte[] getDHMacKey(String myId, String peerId) {
        Map<String, byte[]> myKeys = DH_MAC_KEYS.get(myId);
        if (myKeys == null) return null;
        return myKeys.get(peerId);
    }

    // Loads the shared RSA group (public) key from a file.
    public static void loadThresholdGroupKey(String path) throws IOException {
        THRESHOLD_GROUP_KEY = ThresholdCrypto.loadGroupKey(path);
    }

    // Loads the RSA private key share of a replica from a file.
    public static void loadThresholdKeyShare(String replicaId, String path) throws IOException {
        if (THRESHOLD_GROUP_KEY == null)
            throw new IOException("loadThresholdGroupKey must be called before loadThresholdKeyShare");
        THRESHOLD_KEY_SHARES.put(replicaId, ThresholdCrypto.loadKeyShare(path, THRESHOLD_GROUP_KEY));
    }

    public static GroupKey getThresholdGroupKey() { return THRESHOLD_GROUP_KEY; }

    public static KeyShare getThresholdKeyShare(String replicaId) { return THRESHOLD_KEY_SHARES.get(replicaId); }
}