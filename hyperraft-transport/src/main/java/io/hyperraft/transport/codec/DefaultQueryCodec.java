package io.hyperraft.transport.codec;

import io.hyperraft.core.query.Query;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.record.RecordPayloadCodec;
import io.hyperraft.transport.rpc.QueryRpcCodec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;

/**
 * Versioned deterministic binary encoding for record Queries and supported
 * results.
 */
public final class DefaultQueryCodec implements QueryCodec {
    private static final int VERSION = 1;
    private static final int MAX_TYPE_BYTES = 1024;
    private final RecordPayloadCodec records = RecordPayloadCodec.query();

    @Override
    public byte[] encodeQuery(Query<?> query) {
        if (query == null || !query.getClass().isRecord()) {
            throw new IllegalArgumentException("Default codec supports record Queries only");
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeByte(VERSION);
            writeBytes(
                    out,
                    query.getClass().getName().getBytes(StandardCharsets.UTF_8),
                    MAX_TYPE_BYTES);
            records.writeRecord(out, query, 0);
            return bounded(buffer.toByteArray());
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalArgumentException("Query encode failed", failure);
        }
    }

    @Override
    public Query<?> decodeQuery(byte[] payload) {
        try {
            DataInputStream in = input(payload);
            version(in);
            Class<?> type = load(new String(readBytes(in, MAX_TYPE_BYTES), StandardCharsets.UTF_8));
            if (!Query.class.isAssignableFrom(type) || !type.isRecord()) {
                throw new IllegalArgumentException("encoded type is not a record Query");
            }
            Object value = records.readRecord(in, type, 0);
            end(in);
            return (Query<?>) value;
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalArgumentException("Query decode failed", failure);
        }
    }

    @Override
    public byte[] encodeResult(Query<?> query, Object result) {
        if (query == null) {
            throw new IllegalArgumentException("Query is required");
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeByte(VERSION);
            if (result == null) {
                writeBytes(out, new byte[0], MAX_TYPE_BYTES);
            } else {
                Class<?> type = result.getClass();
                writeBytes(out, type.getName().getBytes(StandardCharsets.UTF_8), MAX_TYPE_BYTES);
                records.writeValue(out, result, 0);
            }
            return bounded(buffer.toByteArray());
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalArgumentException("RESULT_ENCODE_FAILED", failure);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> R decodeResult(Query<R> query, byte[] payload) {
        if (query == null) {
            throw new IllegalArgumentException("Query is required");
        }
        try {
            DataInputStream in = input(payload);
            version(in);
            String name = new String(readBytes(in, MAX_TYPE_BYTES), StandardCharsets.UTF_8);
            Object value = name.isEmpty() ? null : records.readValue(in, load(name), 0);
            end(in);
            Class<?> expected = declaredResultType(query.getClass());
            if (value != null && expected != null && !expected.isInstance(value)) {
                throw new IllegalArgumentException("RESULT_DECODE_FAILED: result type mismatch");
            }
            return (R) value;
        } catch (IOException | ReflectiveOperationException | ClassCastException failure) {
            throw new IllegalArgumentException("RESULT_DECODE_FAILED", failure);
        }
    }

    private static Class<?> declaredResultType(Class<?> queryType) {
        for (Type implemented : queryType.getGenericInterfaces()) {
            if (implemented instanceof ParameterizedType parameter
                    && parameter.getRawType() == Query.class
                    && parameter.getActualTypeArguments()[0] instanceof Class<?> type) {
                return type;
            }
        }
        return null;
    }

    private static Class<?> load(String name) throws ClassNotFoundException {
        if (name.isEmpty()) {
            throw new IllegalArgumentException("missing type name");
        }
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = DefaultQueryCodec.class.getClassLoader();
        }
        return Class.forName(name, false, loader);
    }

    private static DataInputStream input(byte[] payload) {
        if (payload == null || payload.length > QueryRpcCodec.MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Query payload size");
        }
        return new DataInputStream(new ByteArrayInputStream(payload));
    }

    private static byte[] bounded(byte[] bytes) {
        if (bytes.length > QueryRpcCodec.MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Query payload exceeds 32 KiB");
        }
        return bytes;
    }

    private static void version(DataInputStream in) throws IOException {
        if (in.readUnsignedByte() != VERSION) {
            throw new IllegalArgumentException("Query codec version");
        }
    }

    private static void end(DataInputStream in) throws IOException {
        if (in.available() != 0) {
            throw new IllegalArgumentException("trailing Query bytes");
        }
    }

    private static void writeBytes(DataOutputStream out, byte[] value, int limit)
            throws IOException {
        BinaryWriter.putBytes(out, value, limit);
    }

    private static byte[] readBytes(DataInputStream in, int limit) throws IOException {
        return BinaryReader.readBytes(in, limit, false);
    }
}
