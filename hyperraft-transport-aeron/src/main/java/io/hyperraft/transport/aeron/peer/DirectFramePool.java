package io.hyperraft.transport.aeron.peer;

import io.hyperraft.transport.peer.PeerProtocolCodec;

import org.agrona.BufferUtil;
import org.agrona.concurrent.UnsafeBuffer;

import java.nio.ByteBuffer;

/**
 * Owns bounded native storage for fragmented peer frames.
 *
 * <p>The outbound owner's monitor serializes acquisition, return and close. Active
 * and cached buffers share the same slot bound. An idle buffer is freed before
 * growth, and closing defers active-buffer cleanup until its lease is returned.
 */
final class DirectFramePool implements AutoCloseable {
    private static final int MAX_SLOTS = 32;
    private static final int INITIAL_BYTES = 4096;
    private final Slot[] slots;
    private boolean closed;

    DirectFramePool(int outboundCapacity) {
        if (outboundCapacity < 1) {
            throw new IllegalArgumentException("outbound capacity");
        }
        slots = new Slot[Math.min(outboundCapacity, MAX_SLOTS)];
        for (int index = 0; index < slots.length; index++) {
            slots[index] = new Slot();
        }
        slots[0].resize(INITIAL_BYTES);
    }

    /**
     * Borrows one buffer, or returns null while all bounded slots are in use.
     */
    Lease acquire(int length) {
        if (closed) {
            throw new IllegalStateException("frame pool closed");
        }
        if (length < 1 || length > PeerProtocolCodec.MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("peer frame size");
        }
        Slot selected = null;
        for (Slot slot : slots) {
            if (!slot.leased) {
                if (slot.capacity() >= length) {
                    selected = slot;
                    break;
                }
                if (selected == null) {
                    selected = slot;
                }
            }
        }
        if (selected == null) {
            return null;
        }
        if (selected.capacity() < length) {
            selected.resize(length);
        }
        Lease lease = new Lease(selected, length);
        selected.leased = true;
        return lease;
    }

    /**
     * Returns the allocated native bytes, including active and idle buffers.
     */
    long retainedBytes() {
        long result = 0;
        for (Slot slot : slots) {
            result += slot.capacity();
        }
        return result;
    }

    @Override
    public void close() {
        closed = true;
        for (Slot slot : slots) {
            if (!slot.leased) {
                slot.free();
            }
        }
    }

    /**
     * Owns one borrow until terminal publication; close is idempotent.
     */
    final class Lease implements AutoCloseable {
        private Slot slot;
        private final int length;

        private Lease(Slot slot, int length) {
            this.slot = slot;
            this.length = length;
            slot.bytes.wrap(slot.storage, 0, length);
        }

        /**
         * Provides the exact-length offer view while this lease is live.
         */
        UnsafeBuffer bytes() {
            requireLive();
            return slot.bytes;
        }

        /**
         * Encodes once into the retained frame before its first offer attempt.
         */
        void encode(PeerProtocolCodec.Encoding encoding) {
            requireLive();
            slot.storage.clear().limit(length);
            encoding.writeTo(slot.storage);
        }

        private void requireLive() {
            if (slot == null) {
                throw new IllegalStateException("frame lease returned");
            }
        }

        @Override
        public void close() {
            Slot returned = slot;
            slot = null;
            if (returned != null) {
                returned.leased = false;
                if (closed) {
                    returned.free();
                }
            }
        }
    }

    /**
     * Owns an allocation independently of its short-lived borrow handles.
     */
    private static final class Slot {
        private final UnsafeBuffer bytes = new UnsafeBuffer(0, 0);
        private ByteBuffer storage;
        private boolean leased;

        private int capacity() {
            return storage == null ? 0 : storage.capacity();
        }

        private void resize(int length) {
            free();
            storage = ByteBuffer.allocateDirect(length);
        }

        private void free() {
            if (storage != null) {
                ByteBuffer released = storage;
                storage = null;
                bytes.wrap(0, 0);
                BufferUtil.free(released);
            }
        }
    }
}
