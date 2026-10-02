package io.hyperraft.transport.codec;

import io.hyperraft.core.command.Command;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

/** Versioned deterministic binary encoding for record Commands only. */
public final class DefaultCommandCodec implements CommandCodec {
    private static final int VERSION = 1;
    private static final int MAX_PAYLOAD_BYTES = 32 * 1024;
    private static final int MAX_CLASS_BYTES = 1024;
    private final ConcurrentHashMap<Class<?>, Metadata> metadata = new ConcurrentHashMap<>();

    @Override
    public byte[] encode(Command command) {
        if (command == null) {
            throw new IllegalArgumentException("command is required");
        }
        Metadata record = metadata.computeIfAbsent(command.getClass(), DefaultCommandCodec::inspect);
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(buffer);
            output.writeByte(VERSION);
            putBytes(output, command.getClass().getName().getBytes(StandardCharsets.UTF_8),
                    MAX_CLASS_BYTES);
            for (int index = 0; index < record.types.length; index++) {
                writeValue(output, record.types[index], record.accessors[index].invoke(command));
            }
            byte[] encoded = buffer.toByteArray();
            if (encoded.length > MAX_PAYLOAD_BYTES) {
                throw new IllegalArgumentException("encoded Command exceeds 32 KiB");
            }
            return encoded;
        } catch (IOException | IllegalAccessException | InvocationTargetException exception) {
            throw new IllegalArgumentException("Command encode failed", exception);
        }
    }

    @Override
    public Command decode(byte[] payload) {
        if (payload == null || payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Command payload size");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(payload));
            if (input.readUnsignedByte() != VERSION) {
                throw new IllegalArgumentException("Command codec version");
            }
            String className = new String(readBytes(input, MAX_CLASS_BYTES, false),
                    StandardCharsets.UTF_8);
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            if (loader == null) {
                loader = DefaultCommandCodec.class.getClassLoader();
            }
            Class<?> type = Class.forName(className, false, loader);
            Metadata record = metadata.computeIfAbsent(type, DefaultCommandCodec::inspect);
            Object[] fields = new Object[record.types.length];
            for (int index = 0; index < fields.length; index++) {
                fields[index] = readValue(input, record.types[index]);
            }
            if (input.available() != 0) {
                throw new IllegalArgumentException("trailing Command bytes");
            }
            return (Command) record.constructor.newInstance(fields);
        } catch (IOException | ClassNotFoundException | InstantiationException
                 | IllegalAccessException | InvocationTargetException exception) {
            throw new IllegalArgumentException("Command decode failed", exception);
        }
    }

    private static Metadata inspect(Class<?> type) {
        if (!Command.class.isAssignableFrom(type) || !type.isRecord()) {
            throw new IllegalArgumentException("Default codec supports record Commands only: "
                    + type.getName());
        }
        RecordComponent[] components = type.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Method[] accessors = new Method[components.length];
        for (int index = 0; index < components.length; index++) {
            Class<?> field = components[index].getType();
            if (!(field.isPrimitive() && field != void.class) && field != String.class
                    && field != byte[].class && !field.isEnum()) {
                throw new IllegalArgumentException("unsupported Command component: "
                        + components[index].getName() + " of " + type.getName());
            }
            types[index] = field;
            accessors[index] = components[index].getAccessor();
            accessors[index].setAccessible(true);
        }
        try {
            Constructor<?> constructor = type.getDeclaredConstructor(types);
            constructor.setAccessible(true);
            return new Metadata(types, accessors, constructor);
        } catch (NoSuchMethodException exception) {
            throw new IllegalArgumentException("record canonical constructor missing", exception);
        }
    }

    private static void writeValue(DataOutputStream output, Class<?> type, Object value)
            throws IOException {
        if (type == boolean.class) output.writeBoolean((boolean) value);
        else if (type == byte.class) output.writeByte((byte) value);
        else if (type == short.class) output.writeShort((short) value);
        else if (type == int.class) output.writeInt((int) value);
        else if (type == long.class) output.writeLong((long) value);
        else if (type == float.class) output.writeFloat((float) value);
        else if (type == double.class) output.writeDouble((double) value);
        else if (type == String.class) putNullableBytes(output,
                value == null ? null : ((String) value).getBytes(StandardCharsets.UTF_8));
        else if (type == byte[].class) putNullableBytes(output, (byte[]) value);
        else if (type.isEnum()) putNullableBytes(output,
                value == null ? null : ((Enum<?>) value).name().getBytes(StandardCharsets.UTF_8));
        else throw new IllegalArgumentException("unsupported Command component");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object readValue(DataInputStream input, Class<?> type) throws IOException {
        if (type == boolean.class) return input.readBoolean();
        if (type == byte.class) return input.readByte();
        if (type == short.class) return input.readShort();
        if (type == int.class) return input.readInt();
        if (type == long.class) return input.readLong();
        if (type == float.class) return input.readFloat();
        if (type == double.class) return input.readDouble();
        byte[] bytes = readBytes(input, MAX_PAYLOAD_BYTES, true);
        if (bytes == null) return null;
        if (type == byte[].class) return bytes;
        String value = new String(bytes, StandardCharsets.UTF_8);
        if (type == String.class) return value;
        if (type.isEnum()) return Enum.valueOf((Class<? extends Enum>) type, value);
        throw new IllegalArgumentException("unsupported Command component");
    }

    private static void putNullableBytes(DataOutputStream output, byte[] bytes)
            throws IOException {
        if (bytes == null) {
            output.writeInt(-1);
        } else {
            putBytes(output, bytes, MAX_PAYLOAD_BYTES);
        }
    }

    private static void putBytes(DataOutputStream output, byte[] bytes, int limit)
            throws IOException {
        if (bytes.length > limit) {
            throw new IllegalArgumentException("Command component too large");
        }
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    private static byte[] readBytes(DataInputStream input, int limit, boolean nullable)
            throws IOException {
        int length = input.readInt();
        if (nullable && length == -1) return null;
        if (length < 0 || length > limit || length > input.available()) {
            throw new IllegalArgumentException("invalid Command component length");
        }
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        return bytes;
    }

    private record Metadata(Class<?>[] types, Method[] accessors,
                            Constructor<?> constructor) {
    }
}
