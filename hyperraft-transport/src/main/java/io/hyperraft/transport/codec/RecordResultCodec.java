package io.hyperraft.transport.codec;

import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.record.RecordPayloadCodec;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;

/**
 * Owns the bounded record-value result dialect shared by Command and Query codecs.
 *
 * <p>All encoding state is invocation-local; the same instance can serve multiple stripes.
 */
final class RecordResultCodec {
    static final RecordResultCodec COMMAND_RESULTS =
            new RecordResultCodec(io.hyperraft.transport.rpc.WriteRpcCodec.MAX_RESULT_BYTES);
    private static final int VERSION = 1;
    private static final int MAX_TYPE_BYTES = 1024;
    private final int maxBytes;
    private final RecordPayloadCodec records = RecordPayloadCodec.query();

    RecordResultCodec(int maxBytes) {
        this.maxBytes = maxBytes;
    }

    byte[] encode(Object result) {
        try {
            var buffer = new BoundedPayloadOutput(maxBytes);
            var out = new DataOutputStream(buffer);
            out.writeByte(VERSION);
            byte[] type = result == null ? new byte[0]
                    : result.getClass().getName().getBytes(StandardCharsets.UTF_8);
            BinaryWriter.putBytes(out, type, MAX_TYPE_BYTES);
            if (result != null) {
                records.writeValue(out, result, 0);
            }
            return buffer.toByteArray();
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalArgumentException("result encode failed", failure);
        }
    }

    @SuppressWarnings("unchecked")
    <R> R decode(Class<?> requestType, Class<?> contract, byte[] payload) {
        if (payload == null || payload.length > maxBytes) {
            throw new IllegalArgumentException("result payload size");
        }
        try {
            var in = new DataInputStream(new ByteArrayInputStream(payload));
            if (in.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("result codec version");
            }
            String name = new String(BinaryReader.readBytes(in, MAX_TYPE_BYTES, false),
                    StandardCharsets.UTF_8);
            Object value = name.isEmpty() ? null : records.readValue(in, load(name), 0);
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing result bytes");
            }
            Class<?> expected = declaredResultType(requestType, contract);
            if (value != null && expected != null && !expected.isInstance(value)) {
                throw new IllegalArgumentException("result type mismatch");
            }
            return (R) value;
        } catch (IOException | ReflectiveOperationException | ClassCastException failure) {
            throw new IllegalArgumentException("result decode failed", failure);
        }
    }

    private static Class<?> declaredResultType(Class<?> requestType, Class<?> contract) {
        for (Type implemented : requestType.getGenericInterfaces()) {
            if (implemented instanceof ParameterizedType parameter
                    && parameter.getRawType() == contract
                    && parameter.getActualTypeArguments()[0] instanceof Class<?> type) {
                return type;
            }
        }
        return null;
    }

    private static Class<?> load(String name) throws ClassNotFoundException {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        return Class.forName(name, false, loader == null ? RecordResultCodec.class.getClassLoader() : loader);
    }
}
