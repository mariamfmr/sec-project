package pt.tecnico.depchain.membership;

import java.security.PublicKey;
import java.security.KeyPair;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;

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

    public static void loadCsvFile(String path) throws Exception {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] parts = line.split(",", -1);
                if (parts.length < 5) continue;
                String id = parts[0].trim();
                String b64Pub = parts[3].trim();
                String b64Mac = parts[4].trim();
                byte[] pubBytes = Base64.getDecoder().decode(b64Pub);
                byte[] macBytes = Base64.getDecoder().decode(b64Mac);
                PublicKey pk = CryptoUtils.bytesToPublicKey(pubBytes);
                String host = parts[1].trim();
                int port = Integer.parseInt(parts[2].trim());
                register(id, pk, macBytes, host, port);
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

    public static String getHost(String id) { return HOSTS.get(id); }
    
    public static Integer getPort(String id) { return PORTS.get(id); }

    public static Map<String, Integer> getMembersPorts() {
        return new HashMap<>(PORTS);
    }

    public static Map<String, String> getMembersHosts() {
        return new HashMap<>(HOSTS);
    }
}