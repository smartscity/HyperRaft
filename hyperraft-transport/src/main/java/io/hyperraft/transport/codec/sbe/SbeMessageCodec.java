package io.hyperraft.transport.codec.sbe;

import org.agrona.DirectBuffer;
import org.agrona.MutableDirectBuffer;

/**
 * Maps an application value to generated SBE body accessors without a header.
 *
 * <p>Implementations have immutable metadata and must be thread-safe, deterministic,
 * bounded and nonblocking. Allocate mutable flyweights per invocation. Supplied
 * buffers start at body offset zero; never retain them or a view into them.
 * Validate variable lengths before allocating decoded values. Schemas use the
 * standard eight-byte little-endian header and little-endian body encoding.
 */
public interface SbeMessageCodec<T> {
    /**
     * Returns the application Java type, never a primitive class.
     */
    Class<T> javaType();

    /**
     * Returns the exact immutable schema layout accepted by this adapter.
     */
    SbeMessageType messageType();

    /**
     * Calculates the exact body length before allocation; excludes the header.
     * Null is allowed only when this result adapter defines its representation.
     */
    int encodedLength(T value);

    /**
     * Writes the complete body into an exact-sized buffer starting at offset zero.
     * All fields must be initialized, including the representation of null results.
     */
    void encode(T value, MutableDirectBuffer target);

    /**
     * Decodes a validated schema/version from a bounded body starting at zero.
     * Returns independent business state and the exact number of consumed bytes.
     */
    SbeDecoded<T> decode(DirectBuffer source);
}
