package io.hyperraft.transport.codec.record;

/**
 * Existing wire dialects differ in supported types and null representation.
 */
enum RecordEncoding {
    COMMAND {
        @Override
        ValueCodec value(Class<?> type, RecordPayloadCodec records) {
            ValueCodec scalar = ScalarCodecs.find(type, false);
            if (scalar != null) {
                return scalar;
            }
            if (type == String.class || type == byte[].class || type.isEnum()) {
                return BytesValueCodec.forType(type, 32 * 1024, true);
            }
            throw unsupported(type);
        }
    },
    QUERY {
        @Override
        ValueCodec value(Class<?> type, RecordPayloadCodec records) {
            ValueCodec codec = ScalarCodecs.find(type, true);
            if (codec == null) {
                if (type == String.class || type == byte[].class || type.isEnum()) {
                    codec = BytesValueCodec.forType(type, type.isEnum() ? 1024 : 32 * 1024, false);
                } else if (type.isRecord()) {
                    codec = records.nested(type);
                } else {
                    throw unsupported(type);
                }
            }
            return type.isPrimitive() ? codec : new NullableValueCodec(codec);
        }
    };

    abstract ValueCodec value(Class<?> type, RecordPayloadCodec records);

    private static IllegalArgumentException unsupported(Class<?> type) {
        return new IllegalArgumentException("unsupported payload value: " + type.getName());
    }
}
