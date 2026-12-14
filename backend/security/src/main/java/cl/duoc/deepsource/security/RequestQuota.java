package cl.duoc.deepsource.security;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

final class RequestQuota {
    private static final long WINDOW = Duration.ofMinutes(1).toNanos();
    private final Map<String, Counter> counters = new LinkedHashMap<>();
    private final int capacity;
    private final LongSupplier clock;
    private long lastCleanup;

    RequestQuota(int capacity, LongSupplier clock) {
        this.capacity = capacity;
        this.clock = clock;
        lastCleanup = clock.getAsLong();
    }

    synchronized boolean allow(String key, int limit) {
        long now = clock.getAsLong();
        if (now - lastCleanup >= WINDOW) {
            counters.values().removeIf(counter -> now - counter.started >= WINDOW);
            lastCleanup = now;
        }
        var current = counters.get(key);
        if (current == null || now - current.started >= WINDOW) {
            if (current == null && counters.size() == capacity) return false;
            counters.put(key, new Counter(now));
            return true;
        }
        if (current.requests >= limit) return false;
        current.requests++;
        return true;
    }

    private static final class Counter {
        private final long started;
        private int requests = 1;

        private Counter(long started) { this.started = started; }
    }
}
