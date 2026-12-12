package io.hyperraft.client.request;

import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Correlates application and control RPCs across sessions in this class loader.
 *
 * <p>Rebinding a UDP reply endpoint must not reset the sequence. A fresh random
 * origin also separates independent processes probabilistically within the
 * existing positive 63-bit wire field. Never issue the same ID twice locally.
 */
public final class ClientRequestIds implements LongSupplier {
    public static final ClientRequestIds SHARED =
            new ClientRequestIds(new SecureRandom().nextLong(1, Long.MAX_VALUE));

    private final long origin;
    private final AtomicLong next;

    ClientRequestIds(long origin) {
        if (origin <= 0) {
            throw new IllegalArgumentException("non-positive request ID");
        }
        this.origin = origin;
        this.next = new AtomicLong(origin);
    }

    @Override
    public long getAsLong() {
        return next.getAndUpdate(this::successor);
    }

    private long successor(long current) {
        if (current == 0) {
            throw new IllegalStateException("request ID space exhausted");
        }
        long following = current == Long.MAX_VALUE ? 1 : current + 1;
        return following == origin ? 0 : following;
    }
}
