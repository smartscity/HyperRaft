package io.hyperraft.transport.codec.record;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;

/**
 * Compiles field strategies once per Java class without retaining unloaded
 * application classes.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class RecordPayloadCodec {
    private final RecordEncoding encoding;
    private final ClassValue<RecordSchema> schemas =
            new ClassValue<>() {
                @Override
                protected RecordSchema computeValue(Class<?> type) {
                    return inspect(type);
                }
            };

    public void writeRecord(DataOutputStream output, Object value, int depth)
            throws IOException, ReflectiveOperationException {
        checkDepth(depth);
        schemas.get(value.getClass()).write(output, value, depth);
    }

    public Object readRecord(DataInputStream input, Class<?> type, int depth)
            throws IOException, ReflectiveOperationException {
        checkDepth(depth);
        return schemas.get(type).read(input, depth);
    }

    public static RecordPayloadCodec command() {
        return new RecordPayloadCodec(RecordEncoding.COMMAND);
    }

    public static RecordPayloadCodec query() {
        return new RecordPayloadCodec(RecordEncoding.QUERY);
    }

    public void writeValue(DataOutputStream output, Object value, int depth)
            throws IOException, ReflectiveOperationException {
        value(value.getClass()).write(output, value, depth);
    }

    public Object readValue(DataInputStream input, Class<?> type, int depth)
            throws IOException, ReflectiveOperationException {
        return value(type).read(input, depth);
    }

    private ValueCodec value(Class<?> type) {
        return encoding.value(type, this);
    }

    ValueCodec nested(Class<?> type) {
        return new ValueCodec() {
            @Override
            public void write(DataOutputStream output, Object value, int depth)
                    throws IOException, ReflectiveOperationException {
                checkDepth(depth);
                writeRecord(output, value, depth + 1);
            }

            @Override
            public Object read(DataInputStream input, int depth)
                    throws IOException, ReflectiveOperationException {
                checkDepth(depth);
                return readRecord(input, type, depth + 1);
            }
        };
    }

    private RecordSchema inspect(Class<?> type) {
        if (!type.isRecord()) {
            throw new IllegalArgumentException("record required: " + type.getName());
        }
        RecordComponent[] components = type.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        List<RecordSchema.Field> fields = new ArrayList<>(components.length);
        for (int index = 0; index < components.length; index++) {
            var accessor = components[index].getAccessor();
            accessor.setAccessible(true);
            types[index] = components[index].getType();
            fields.add(new RecordSchema.Field(accessor, value(types[index])));
        }
        try {
            var constructor = type.getDeclaredConstructor(types);
            constructor.setAccessible(true);
            return new RecordSchema(constructor, List.copyOf(fields));
        } catch (NoSuchMethodException failure) {
            throw new IllegalArgumentException("record constructor missing", failure);
        }
    }

    private static void checkDepth(int depth) {
        if (depth > 16) {
            throw new IllegalArgumentException("payload nesting too deep");
        }
    }
}
