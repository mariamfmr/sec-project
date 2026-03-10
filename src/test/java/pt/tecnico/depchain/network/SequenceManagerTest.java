package pt.tecnico.depchain.network;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

// Verifies repeated calls for the same sender id produce increasing sequence numbers.
class SequenceManagerTest {
    @Test
    void incrementsSequentiallyForSameId() {
        String id = "seq-test-" + System.nanoTime();
        assertEquals(1L, SequenceManager.next(id));
        assertEquals(2L, SequenceManager.next(id));
        assertEquals(3L, SequenceManager.next(id));
    }

    // Verifies different sender ids maintain independent sequence counters.
    @Test
    void independentCountersPerSender() {
        String a = "sender-a-" + System.nanoTime();
        String b = "sender-b-" + System.nanoTime();
        assertEquals(1L, SequenceManager.next(a));
        assertEquals(1L, SequenceManager.next(b));
        assertEquals(2L, SequenceManager.next(a));
        assertEquals(2L, SequenceManager.next(b));
    }

    // Verifies concurrent increments for one sender id are unique and within the expected range.
    @Test
    void concurrentIncrementsAreUnique() throws InterruptedException {
        String id = "concurrent-" + System.nanoTime();
        int threads = 10;
        Set<Long> results = ConcurrentHashMap.newKeySet();
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                results.add(SequenceManager.next(id));
            });
        }

        ready.await();
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals(threads, results.size(), "All increments must produce unique sequence numbers");
        assertTrue(results.stream().allMatch(v -> v >= 1 && v <= threads),
                   "All values must be in [1.." + threads + "]");
    }
}
