package pt.tecnico.depchain.network;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class SequenceManager {
    private static final ConcurrentHashMap<String, AtomicLong> counters = new ConcurrentHashMap<>();

    private SequenceManager() {}

    // Returns the next monotonically increasing sequence number for the given sender id.
    public static long next(String id) {
        AtomicLong counter = counters.computeIfAbsent(id, k -> new AtomicLong(0));
        long seq = counter.incrementAndGet();
        // System.out.println("[SEQ] " + id + " -> " + seq + " thread=" + Thread.currentThread().getName());
        return seq;
    }
}