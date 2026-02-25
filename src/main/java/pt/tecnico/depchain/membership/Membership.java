package pt.tecnico.depchain.membership;

import java.security.PublicKey;
import java.security.KeyPair;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Map;
import java.util.Set;

import pt.tecnico.depchain.crypto.CryptoUtils;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Base64;

// TODO: Generate the public keys and MAC keys for all nodes at startup and distribute them

public final class Membership {
    private static final Map<String, PublicKey> PUBLIC_KEYS = new ConcurrentHashMap<>();
    private static final Map<String, byte[]> MAC_KEYS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicLong> LAST_SEQS = new ConcurrentHashMap<>();

    private Membership() {}

    public static void register(String id, PublicKey pubKey, byte[] macKey) {
        if (id == null) return;
        if (pubKey != null) PUBLIC_KEYS.put(id, pubKey);
        if (macKey != null) MAC_KEYS.put(id, macKey);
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

        /**
     * Usage: mvn exec:java -Dexec.mainClass=pt.tecnico.depchain.membership.Membership -Dexec.args="node1 localhost 9000"
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("Usage: Membership <id> <host> <port>");
            return;
        }
        String id = args[0];
        String host = args[1];
        String port = args[2];

        KeyPair kp = CryptoUtils.generateECKeyPair();
        byte[] macKey = CryptoUtils.generateHmacKey();

        String pubB64 = Base64.getEncoder().encodeToString(CryptoUtils.publicKeyToBytes(kp.getPublic()));
        String macB64 = Base64.getEncoder().encodeToString(macKey);

        // print CSV line: id,host,port,base64_pubkey,base64_mackey
        System.out.println(id + "," + host + "," + port + "," + pubB64 + "," + macB64);
    }
}