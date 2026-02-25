package pt.tecnico.depchain.network;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ConcurrentHashMap;

public final class SequenceManager {
    private static final ConcurrentHashMap<String, AtomicLong> counters = new ConcurrentHashMap<>();

    private SequenceManager() {}

    public static long next(String id) {
        AtomicLong counter = counters.computeIfAbsent(id, k -> new AtomicLong(0));
        return counter.incrementAndGet();
    }
}