package io.hyperraft.control.leadership;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.zip.CRC32C;

/**
 * Owns the checksummed v1 leadership journal image and its bounded JSON encoding.
 *
 * <p>All persisted long values are decimal strings; duplicate properties, missing
 * evidence and unknown lifecycle variants fail closed. No default typing is enabled.
 */
final class LeadershipJournalCodec {
    static final int MAGIC = 0x48525452;
    static final int MANIFEST_MAGIC = 0x4852544d;
    static final int MAX_FILE = 16 * 1024 * 1024;
    static final int MAX_RECORD = 8 * 1024;
    private static final ObjectMapper JSON = mapper();

    private LeadershipJournalCodec() {}

    static byte[] encode(Object value, int magic, int maxBytes) throws IOException {
        byte[] body = JSON.writeValueAsBytes(value);
        if (body.length > maxBytes - 16) {
            throw new IOException("leadership image bound exceeded");
        }
        ByteBuffer out = ByteBuffer.allocate(body.length + 16);
        out.putInt(magic).putInt(1).putInt(body.length).put(body);
        CRC32C crc = new CRC32C();
        crc.update(out.array(), 0, out.position());
        out.putInt((int) crc.getValue());
        return out.array();
    }

    static <T> T decode(byte[] raw, int magic, int maxBytes, Class<T> type) throws IOException {
        if (raw == null || raw.length < 16 || raw.length > maxBytes) {
            throw new IOException("missing or invalid leadership image size");
        }
        ByteBuffer in = ByteBuffer.wrap(raw);
        if (in.getInt() != magic || in.getInt() != 1 || in.getInt() != raw.length - 16) {
            throw new IOException("invalid leadership image header");
        }
        CRC32C crc = new CRC32C();
        crc.update(raw, 0, raw.length - 4);
        if ((int) crc.getValue() != in.getInt(raw.length - 4)) {
            throw new IOException("invalid leadership image checksum");
        }
        return JSON.readValue(raw, 12, raw.length - 16, type);
    }

    static int recordSize(LeadershipTransferIntent record) throws IOException {
        return JSON.writeValueAsBytes(record).length;
    }

    static int nodeEvidenceSize(java.util.List<io.hyperraft.core.identity.NodeId> nodes) throws IOException {
        return JSON.writeValueAsBytes(nodes).length;
    }

    private static ObjectMapper mapper() {
        var json = new ObjectMapper();
        json.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(20).maxStringLength(MAX_RECORD).build());
        json.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        json.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        json.enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
        json.enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
        // Persistence schema is deliberately strict; upgrades require a version migration.
        json.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        var module = new SimpleModule();
        module.addSerializer(Long.class, ToStringSerializer.instance);
        module.addSerializer(Long.TYPE, ToStringSerializer.instance);
        var longs = new DecimalLong();
        module.addDeserializer(Long.class, longs);
        module.addDeserializer(Long.TYPE, longs);
        json.registerModule(module);
        return json;
    }

    private static final class DecimalLong extends JsonDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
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
