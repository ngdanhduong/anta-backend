package vn.anta.booking;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import vn.anta.booking.store.BookingStore;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@TestPropertySource(properties = {
        "eureka.client.enabled=false",
        "anta.internal.key=test-mesh-key"
})
class BookingServiceApplicationTests {

    @Autowired
    private BookingStore store;

    @Test
    void concurrentHoldsCannotDoubleBookSameSlot() throws Exception {
        Instant start = Instant.now().plus(36, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
        Instant end = start.plus(1, ChronoUnit.HOURS);
        String yardId = "yard-conc-" + UUID.randomUUID();

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                gate.await();
                Instant now = Instant.now();
                boolean ok = store.trySaveHold(
                        new BookingStore.HoldRecord("hold-" + idx + "-" + UUID.randomUUID(), "u-" + idx, yardId, "br-1", start, end, 150000L, now.plus(10, ChronoUnit.MINUTES)),
                        now,
                        () -> false
                );
                if (ok) wins.incrementAndGet();
                return null;
            }));
        }
        gate.countDown();
        for (Future<?> f : futures) f.get(10, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertEquals(1, wins.get(), "Exactly one concurrent hold must win the slot");
    }
}
