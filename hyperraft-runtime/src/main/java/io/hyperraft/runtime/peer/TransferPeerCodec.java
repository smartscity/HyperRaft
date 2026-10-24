package io.hyperraft.runtime.peer;

import io.hyperraft.core.protocol.TicketedTimeoutNow;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.transport.codec.TransferTicketCodec;
import java.nio.BufferOverflowException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Encodes the versioned TimeoutNow body without accepting legacy bare triggers.
 */
public final class TransferPeerCodec {
    private static final int MAX_BYTES = 64 * 1024;

    private TransferPeerCodec() {}

    /**
     * Encodes a bounded version-1 body for the Peer v2 envelope.
     */
    public static byte[] encode(TicketedTimeoutNow trigger) {
        ByteBuffer out = ByteBuffer.allocate(MAX_BYTES);
        try {
            out.put((byte) 1);
            TransferTicketCodec.write(out, trigger.ticket());
            out.putLong(trigger.barrierIndex());
            return Arrays.copyOf(out.array(), out.position());
        } catch (BufferOverflowException failure) {
            throw new IllegalArgumentException("transfer trigger exceeds frame bound", failure);
        }
    }

    /**
     * Decodes an exact body, rejecting unknown versions and incomplete evidence.
     */
    public static TicketedTimeoutNow decode(byte[] payload) {
        if (payload.length < 1 || payload.length > MAX_BYTES) {
            throw new IllegalArgumentException("invalid transfer trigger size");
        }
        ByteBuffer in = ByteBuffer.wrap(payload);
        try {
            if (in.get() != 1) {
                throw new IllegalArgumentException("unsupported transfer trigger body");
            }
            var result = new TicketedTimeoutNow(TransferTicketCodec.read(in), in.getLong());
            BinaryReader.requireEnd(in);
            return result;
        } catch (BufferUnderflowException failure) {
            throw new IllegalArgumentException("truncated transfer trigger", failure);
        }
    }
}
