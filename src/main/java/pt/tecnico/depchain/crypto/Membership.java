package pt.tecnico.depchain.crypto;

import java.security.PublicKey;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Map;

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

    public static PublicKey getPublicKey(String id) {
        return PUBLIC_KEYS.get(id);
    }

    public static byte[] getMacKey(String id) {
        return MAC_KEYS.get(id);
    }
}