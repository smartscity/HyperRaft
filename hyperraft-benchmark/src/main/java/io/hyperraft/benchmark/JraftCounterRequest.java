package io.hyperraft.benchmark;

import io.hyperraft.core.identity.GroupId;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Bounds the benchmark-only native RPC Group envelope around Counter bytes.
 *
 * <p>The replicated command remains exactly the configured payload size.
 * The transport envelope adds four length bytes and the ASCII Group name.
 */
record JraftCounterRequest(GroupId group, byte[] payload) {
    JraftCounterRequest {
        if (group == null || !group.value().matches("[A-Za-z0-9_-]{1,80}")
                || payload == null || payload.length < 12 || payload.length > 16384) {
            throw new IllegalArgumentException("invalid Counter request");
        }
        payload = payload.clone();
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }

    byte[] encode() {
        byte[] name = group.value().getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(Integer.BYTES + name.length + payload.length)
                .putInt(name.length).put(name).put(payload).array();
    }

    static JraftCounterRequest decode(byte[] bytes) {
        if (bytes == null || bytes.length < 17 || bytes.length > 16468) {
            throw new IllegalArgumentException("Counter envelope size");
        }
        ByteBuffer input = ByteBuffer.wrap(bytes);
        int length = input.getInt();
        if (length < 1 || length > 80 || input.remaining() - length < 12
                || input.remaining() - length > 16384) {
            throw new IllegalArgumentException("Counter envelope lengths");
        }
        byte[] name = new byte[length];
        input.get(name);
        byte[] payload = new byte[input.remaining()];
        input.get(payload);
        return new JraftCounterRequest(new GroupId(new String(name, StandardCharsets.US_ASCII)), payload);
    }
}
