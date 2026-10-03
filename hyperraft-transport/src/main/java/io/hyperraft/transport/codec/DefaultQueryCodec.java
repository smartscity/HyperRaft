package io.hyperraft.transport.codec;

import io.hyperraft.core.query.Query;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

/** Versioned deterministic binary encoding for record Queries and supported results. */
public final class DefaultQueryCodec implements QueryCodec {
    private static final int VERSION = 1;
    private static final int MAX_BYTES = 32 * 1024;
    private static final int MAX_TYPE_BYTES = 1024;
    private static final int MAX_DEPTH = 16;
    private final ConcurrentHashMap<Class<?>, Metadata> records = new ConcurrentHashMap<>();

    @Override
    public byte[] encodeQuery(Query<?> query) {
        if (query == null || !query.getClass().isRecord()) {
            throw new IllegalArgumentException("Default codec supports record Queries only");
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeByte(VERSION);
            writeBytes(out, query.getClass().getName().getBytes(StandardCharsets.UTF_8),
                    MAX_TYPE_BYTES);
            writeRecord(out, query.getClass(), query, 0);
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
            Class<?> type = load(new String(readBytes(in, MAX_TYPE_BYTES),
                    StandardCharsets.UTF_8));
            if (!Query.class.isAssignableFrom(type) || !type.isRecord()) {
                throw new IllegalArgumentException("encoded type is not a record Query");
            }
            Object value = readRecord(in, type, 0);
            end(in);
            return (Query<?>) value;
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalArgumentException("Query decode failed", failure);
        }
    }

    @Override
    public byte[] encodeResult(Query<?> query, Object result) {
        if (query == null) throw new IllegalArgumentException("Query is required");
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeByte(VERSION);
            if (result == null) {
                writeBytes(out, new byte[0], MAX_TYPE_BYTES);
            } else {
                Class<?> type = result.getClass();
                supported(type);
                writeBytes(out, type.getName().getBytes(StandardCharsets.UTF_8),
                        MAX_TYPE_BYTES);
                writeValue(out, type, result, 0);
            }
            return bounded(buffer.toByteArray());
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalArgumentException("RESULT_ENCODE_FAILED", failure);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> R decodeResult(Query<R> query, byte[] payload) {
        if (query == null) throw new IllegalArgumentException("Query is required");
        try {
            DataInputStream in = input(payload);
            version(in);
            String name = new String(readBytes(in, MAX_TYPE_BYTES), StandardCharsets.UTF_8);
            Object value = name.isEmpty() ? null : readValue(in, load(name), 0);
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
        if (name.isEmpty()) throw new IllegalArgumentException("missing type name");
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) loader = DefaultQueryCodec.class.getClassLoader();
        return Class.forName(name, false, loader);
    }

    private static void supported(Class<?> type) {
        if (type == Boolean.class || type == Byte.class || type == Short.class
                || type == Integer.class || type == Long.class || type == Float.class
                || type == Double.class || type == String.class || type == byte[].class
                || type == boolean.class || type == byte.class || type == short.class
                || type == int.class || type == long.class || type == float.class
                || type == double.class || type.isEnum() || type.isRecord()) return;
        throw new IllegalArgumentException("unsupported Query value type: " + type.getName());
    }

    private Metadata inspect(Class<?> type) {
        if (!type.isRecord()) throw new IllegalArgumentException("record required: " + type);
        RecordComponent[] components = type.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Method[] accessors = new Method[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            supported(types[i]);
            accessors[i] = components[i].getAccessor();
            accessors[i].setAccessible(true);
        }
        try {
            Constructor<?> constructor = type.getDeclaredConstructor(types);
            constructor.setAccessible(true);
            return new Metadata(types, accessors, constructor);
        } catch (NoSuchMethodException failure) {
            throw new IllegalArgumentException("record constructor missing", failure);
        }
    }

    private void writeRecord(DataOutputStream out, Class<?> type, Object value, int depth)
            throws IOException, ReflectiveOperationException {
        depth(depth);
        Metadata record = records.computeIfAbsent(type, this::inspect);
        for (int i = 0; i < record.types.length; i++) {
            writeValue(out, record.types[i], record.accessors[i].invoke(value), depth + 1);
        }
    }

    private Object readRecord(DataInputStream in, Class<?> type, int depth)
            throws IOException, ReflectiveOperationException {
        depth(depth);
        Metadata record = records.computeIfAbsent(type, this::inspect);
        Object[] fields = new Object[record.types.length];
        for (int i = 0; i < fields.length; i++) {
            fields[i] = readValue(in, record.types[i], depth + 1);
        }
        return record.constructor.newInstance(fields);
    }

    private void writeValue(DataOutputStream out, Class<?> type, Object value, int depth)
            throws IOException, ReflectiveOperationException {
        depth(depth);
        supported(type);
        if (!type.isPrimitive()) {
            out.writeBoolean(value != null);
            if (value == null) return;
        }
        if (type == boolean.class || type == Boolean.class) out.writeBoolean((boolean) value);
        else if (type == byte.class || type == Byte.class) out.writeByte((byte) value);
        else if (type == short.class || type == Short.class) out.writeShort((short) value);
        else if (type == int.class || type == Integer.class) out.writeInt((int) value);
        else if (type == long.class || type == Long.class) out.writeLong((long) value);
        else if (type == float.class || type == Float.class) out.writeFloat((float) value);
        else if (type == double.class || type == Double.class) out.writeDouble((double) value);
        else if (type == String.class) writeBytes(out,
                ((String) value).getBytes(StandardCharsets.UTF_8), MAX_BYTES);
        else if (type == byte[].class) writeBytes(out, (byte[]) value, MAX_BYTES);
        else if (type.isEnum()) writeBytes(out,
                ((Enum<?>) value).name().getBytes(StandardCharsets.UTF_8), MAX_TYPE_BYTES);
        else writeRecord(out, type, value, depth + 1);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Object readValue(DataInputStream in, Class<?> type, int depth)
            throws IOException, ReflectiveOperationException {
        depth(depth);
        supported(type);
        if (!type.isPrimitive() && !in.readBoolean()) return null;
        if (type == boolean.class || type == Boolean.class) return in.readBoolean();
        if (type == byte.class || type == Byte.class) return in.readByte();
        if (type == short.class || type == Short.class) return in.readShort();
        if (type == int.class || type == Integer.class) return in.readInt();
        if (type == long.class || type == Long.class) return in.readLong();
        if (type == float.class || type == Float.class) return in.readFloat();
        if (type == double.class || type == Double.class) return in.readDouble();
        if (type == String.class) return new String(readBytes(in, MAX_BYTES),
                StandardCharsets.UTF_8);
        if (type == byte[].class) return readBytes(in, MAX_BYTES);
        if (type.isEnum()) return Enum.valueOf((Class<? extends Enum>) type,
                new String(readBytes(in, MAX_TYPE_BYTES), StandardCharsets.UTF_8));
        return readRecord(in, type, depth + 1);
    }

    private static void depth(int value) {
        if (value > MAX_DEPTH) throw new IllegalArgumentException("Query nesting too deep");
    }

    private static DataInputStream input(byte[] payload) {
        if (payload == null || payload.length > MAX_BYTES) {
            throw new IllegalArgumentException("Query payload size");
        }
        return new DataInputStream(new ByteArrayInputStream(payload));
    }

    private static byte[] bounded(byte[] bytes) {
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("Query payload exceeds 32 KiB");
        return bytes;
    }

    private static void version(DataInputStream in) throws IOException {
        if (in.readUnsignedByte() != VERSION) throw new IllegalArgumentException("Query codec version");
    }

    private static void end(DataInputStream in) throws IOException {
        if (in.available() != 0) throw new IllegalArgumentException("trailing Query bytes");
    }

    private static void writeBytes(DataOutputStream out, byte[] value, int limit)
            throws IOException {
        if (value.length > limit) throw new IllegalArgumentException("Query field too large");
        out.writeInt(value.length);
        out.write(value);
    }

    private static byte[] readBytes(DataInputStream in, int limit) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > limit || length > in.available()) {
            throw new IllegalArgumentException("Query field length");
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return bytes;
    }

    private record Metadata(Class<?>[] types, Method[] accessors,
                            Constructor<?> constructor) { }
}
