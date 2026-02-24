package pt.tecnico.depchain.network;

import java.util.concurrent.atomic.AtomicLong;

public final class SequenceManager {
    private static final AtomicLong counter = new AtomicLong(0);

    private SequenceManager() {}

    public static long next(String id) {
        return counter.incrementAndGet();
    }
}