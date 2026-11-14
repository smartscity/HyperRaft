package io.hyperraft.transport.peer;

import java.nio.ByteBuffer;

/**
 * Supplies immutable, bounded peer payload bytes without requiring an aggregate array.
 *
 * <p>Implementations retain only owned immutable values, are nonblocking and produce
 * identical bytes on repeated or concurrent writes. The destination belongs to the
 * caller and must not be retained. A successful write advances exactly {@link #length()}
 * bytes; implementations must respect its limit and preserve its byte order.
 */
public interface PayloadEncoding {
    /**
     * Returns the stable encoded byte length for every write of this immutable value.
     */
    int length();

    /**
     * Writes exactly one payload at the supplied position without retaining the target.
     */
    void writeTo(ByteBuffer destination);
}
