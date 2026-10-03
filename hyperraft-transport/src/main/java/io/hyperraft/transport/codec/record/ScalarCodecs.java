package io.hyperraft.transport.codec.record;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;

/**
 * Fixed scalar strategies; schema compilation chooses once instead of branching
 * per field.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ScalarCodecs {
    private static final Map<Class<?>, ValueCodec> PRIMITIVES =
            Map.of(
                    boolean.class,
                            of(
                                    (out, value) -> out.writeBoolean((boolean) value),
                                    DataInputStream::readBoolean),
                    byte.class,
                            of(
                                    (out, value) -> out.writeByte((byte) value),
                                    DataInputStream::readByte),
                    short.class,
                            of(
                                    (out, value) -> out.writeShort((short) value),
                                    DataInputStream::readShort),
                    int.class,
                            of((out, value) -> out.writeInt((int) value), DataInputStream::readInt),
                    long.class,
                            of(
                                    (out, value) -> out.writeLong((long) value),
                                    DataInputStream::readLong),
                    float.class,
                            of(
                                    (out, value) -> out.writeFloat((float) value),
                                    DataInputStream::readFloat),
                    double.class,
                            of(
                                    (out, value) -> out.writeDouble((double) value),
                                    DataInputStream::readDouble));
    private static final Map<Class<?>, Class<?>> BOXED =
            Map.of(
                    Boolean.class,
                    boolean.class,
                    Byte.class,
                    byte.class,
                    Short.class,
                    short.class,
                    Integer.class,
                    int.class,
                    Long.class,
                    long.class,
                    Float.class,
                    float.class,
                    Double.class,
                    double.class);

    static ValueCodec find(Class<?> type, boolean boxed) {
        return PRIMITIVES.get(boxed ? BOXED.getOrDefault(type, type) : type);
    }

    private static ValueCodec of(Writer writer, Reader reader) {
        return new ValueCodec() {
            @Override
            public void write(DataOutputStream output, Object value, int depth) throws IOException {
                writer.write(output, value);
            }

            @Override
            public Object read(DataInputStream input, int depth) throws IOException {
                return reader.read(input);
            }
        };
    }

    private interface Writer {
        void write(DataOutputStream output, Object value) throws IOException;
    }

    private interface Reader {
        Object read(DataInputStream input) throws IOException;
    }
}
