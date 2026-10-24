package io.hyperraft.transport.rpc;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Encodes the bounded JSON bodies introduced by Admin v6.
 *
 * <p>All long values use decimal strings. Unknown fields are tolerated for
 * read observations, but missing constructor invariants, duplicate properties,
 * unknown enums, unsupported schemas and trailing JSON are rejected.
 */
final class AdminObservationCodec {
    private static final int MAX_BYTES = 64 * 1024;
    private static final ObjectMapper JSON = mapper();

    private AdminObservationCodec() {}

    static void write(ByteBuffer out, Object value) {
        try {
            byte[] bytes = JSON.writeValueAsBytes(value);
            if (bytes.length > MAX_BYTES) {
                throw new IllegalArgumentException("Admin observation too large");
            }
            out.putInt(1);
            BinaryWriter.putBytes(out, bytes);
        } catch (IOException failure) {
            throw new IllegalArgumentException("invalid Admin observation", failure);
        }
    }

    static <T> T read(ByteBuffer in, Class<T> type) {
        if (in.getInt() != 1) {
            throw new IllegalArgumentException("unsupported observation schema");
        }
        byte[] bytes = BinaryReader.readBytes(in, MAX_BYTES);
        try {
            return JSON.readValue(bytes, type);
        } catch (IOException failure) {
            throw new IllegalArgumentException("invalid Admin observation", failure);
        }
    }

    private static ObjectMapper mapper() {
        var json = new ObjectMapper();
        json.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(16).maxStringLength(MAX_BYTES).build());
        json.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        json.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        json.enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
        json.enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
        json.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        var module = new SimpleModule();
        module.addSerializer(Long.class, ToStringSerializer.instance);
        module.addSerializer(Long.TYPE, ToStringSerializer.instance);
        var longs = new DecimalLong();
        module.addDeserializer(Long.class, longs);
        module.addDeserializer(Long.TYPE, longs);
        json.registerModule(module);
        AdminGovernanceJson.configure(json);
        return json;
    }

    private static final class DecimalLong extends JsonDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context)
                throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)
                    || !parser.getText().matches("0|[1-9][0-9]{0,18}")) {
                throw new IOException("expected nonnegative decimal long string");
            }
            try {
                return Long.parseLong(parser.getText());
            } catch (NumberFormatException overflow) {
                throw new IOException("long overflow", overflow);
            }
        }
    }
}
