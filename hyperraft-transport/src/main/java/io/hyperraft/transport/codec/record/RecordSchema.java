package io.hyperraft.transport.codec.record;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Immutable reflection plan; owns construction and the ordered field
 * strategies.
 */
record RecordSchema(Constructor<?> constructor, List<Field> fields) {
    void write(DataOutputStream output, Object value, int depth)
            throws IOException, ReflectiveOperationException {
        requireFieldDepth(depth);
        for (Field field : fields) {
            field.codec().write(output, field.accessor().invoke(value), depth + 1);
        }
    }

    Object read(DataInputStream input, int depth) throws IOException, ReflectiveOperationException {
        requireFieldDepth(depth);
        Object[] values = new Object[fields.size()];
        for (int index = 0; index < values.length; index++) {
            values[index] = fields.get(index).codec().read(input, depth + 1);
        }
        return constructor.newInstance(values);
    }

    private void requireFieldDepth(int depth) {
        if (depth >= 16 && !fields.isEmpty()) {
            throw new IllegalArgumentException("payload nesting too deep");
        }
    }

    record Field(Method accessor, ValueCodec codec) {}
}
