package io.hyperraft.benchmark;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Bounded concurrent log histogram, 128 bins per power of two (~0.55% resolution).
 */
public final class LatencyHistogram {
    private static final int BINS = 64 * 128;
    private final AtomicLongArray counts = new AtomicLongArray(BINS);
    private final AtomicLong total = new AtomicLong();
    private final AtomicLong maximum = new AtomicLong();

    public void record(long nanoseconds) {
        long value = Math.max(1, nanoseconds);
        int power = 63 - Long.numberOfLeadingZeros(value);
        long base = 1L << power;
        int fraction = power < 7
                ? (int) Math.min(127, ((value - base) * 128L) / base)
                : (int) Math.min(127, (value - base) / (base / 128));
        counts.incrementAndGet(power * 128 + fraction);
        total.incrementAndGet();
        maximum.accumulateAndGet(value, Math::max);
    }

    /**
     * Returns sparse raw bins after all request callbacks have completed.
     *
     * <p>This is not an atomic snapshot during concurrent recording.
     */
    public java.util.List<Bucket> snapshot() {
        java.util.List<Bucket> buckets = new java.util.ArrayList<>();
        for (int index = 0; index < BINS; index++) {
            long count = counts.get(index);
            if (count > 0) {
                buckets.add(new Bucket(index, lowerBound(index), count));
            }
        }
        return java.util.List.copyOf(buckets);
    }

    private static long lowerBound(int index) {
        int power = index / 128;
        long base = 1L << power;
        return base + (power < 7 ? base * (index % 128) / 128
                : (base / 128) * (index % 128));
    }

    /**
     * A nonempty bin, retaining its index, inclusive lower bound and count.
     */
    public record Bucket(int index, long lowerBoundNanos, long count) {
    }

    public long count() { return total.get(); }
    public long maxNanos() { return maximum.get(); }

    public long percentile(double percentile) {
        if (percentile < 0 || percentile > 100) throw new IllegalArgumentException();
        long size = count();
        if (size == 0) return 0;
        long rank = Math.max(1, (long) Math.ceil(size * percentile / 100.0));
        long seen = 0;
        for (int index = 0; index < BINS; index++) {
            seen += counts.get(index);
            if (seen >= rank) {
                int power = index / 128;
                long base = 1L << power;
                return lowerBound(index);
            }
        }
        return maximum.get();
    }
}
