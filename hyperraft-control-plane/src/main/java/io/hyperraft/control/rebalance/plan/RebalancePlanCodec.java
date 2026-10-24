package io.hyperraft.control.rebalance.plan;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.zip.CRC32C;

/**
 * Owns the bounded S2 persistence envelope and canonical plan identity.
 *
 * <p>The schema uses decimal strings for every long, including signed count
 * deltas. Canonical hashing also converts small integer schema fields to decimal
 * strings; it sorts object keys and preserves semantic array order. JSON spelling
 * and property order do not determine identity. Unknown fields fail closed.
 */
public final class RebalancePlanCodec {
    static final int MANIFEST_MAGIC = 0x4852534d;
    static final int PLAN_MAGIC = 0x4852504c;
    static final int STATE_MAGIC = 0x48525354;
    public static final int MAX_PLAN = 1024 * 1024;
    static final int MAX_STATE = 64 * 1024 * 1024;
    private static final ObjectMapper JSON = mapper();

    private RebalancePlanCodec() {}

    public static String digest(PreparedRebalancePlan plan) {
        return CanonicalGovernanceEncoding.digest("hyperraft-rebalance-plan-v1", canonical(JSON.valueToTree(plan)));
    }

    public static String requestDigest(RebalancePlanRequest request) {
        return CanonicalGovernanceEncoding.digest("hyperraft-rebalance-create-v1", canonical(JSON.valueToTree(request)));
    }

    static String evidenceDigest(Object evidence) {
        return CanonicalGovernanceEncoding.digest("hyperraft-rebalance-history-v1", canonical(JSON.valueToTree(evidence)));
    }

    static int size(Object value) throws IOException {
        return JSON.writeValueAsBytes(value).length;
    }

    static byte[] encode(Object value, int magic, int maximum) throws IOException {
        byte[] body = JSON.writeValueAsBytes(value);
        if (body.length > maximum - 16) {
            throw new IOException("S2 image exceeds its bound");
        }
        ByteBuffer out = ByteBuffer.allocate(body.length + 16);
        out.putInt(magic).putInt(1).putInt(body.length).put(body);
        CRC32C crc = new CRC32C();
        crc.update(out.array(), 0, out.position());
        out.putInt((int) crc.getValue());
        return out.array();
    }

    static <T> T decode(byte[] bytes, int magic, int maximum, Class<T> type) throws IOException {
        if (bytes == null || bytes.length < 16 || bytes.length > maximum) {
            throw new IOException("missing or oversized S2 image");
        }
        ByteBuffer in = ByteBuffer.wrap(bytes);
        if (in.getInt() != magic || in.getInt() != 1 || in.getInt() != bytes.length - 16) {
            throw new IOException("invalid S2 header");
        }
        CRC32C crc = new CRC32C();
        crc.update(bytes, 0, bytes.length - 4);
        if ((int) crc.getValue() != in.getInt(bytes.length - 4)) {
            throw new IOException("invalid S2 checksum");
        }
        return JSON.readValue(bytes, 12, bytes.length - 16, type);
    }

    private static Object canonical(JsonNode value) {
        if (value.isNull()) {
            return null;
        }
        if (value.isBoolean()) {
            return value.booleanValue();
        }
        if (value.isTextual() || value.isIntegralNumber()) {
            return value.asText();
        }
        if (value.isArray()) {
            var array = new ArrayList<>();
            value.forEach(item -> array.add(canonical(item)));
            return array;
        }
        if (value.isObject()) {
            var object = new LinkedHashMap<String, Object>();
            value.properties().forEach(entry -> object.put(entry.getKey(), canonical(entry.getValue())));
            return object;
        }
        throw new IllegalArgumentException("non-canonical plan value");
    }

    private static ObjectMapper mapper() {
        var json = new ObjectMapper();
        json.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(30).maxStringLength(MAX_PLAN).build());
        json.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        json.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        json.enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
        json.enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
        json.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        var module = new SimpleModule();
        module.addSerializer(Long.class, ToStringSerializer.instance);
        module.addSerializer(Long.TYPE, ToStringSerializer.instance);
        module.addDeserializer(Long.class, new DecimalLong());
        module.addDeserializer(Long.TYPE, new DecimalLong());
        json.registerModule(module);
        RebalancePersistenceTypes.configure(json);
        return json;
    }

    private static final class DecimalLong extends JsonDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)
                    || !parser.getText().matches("0|-?[1-9][0-9]{0,18}")) {
                throw new IOException("expected canonical decimal long string");
            }
            try {
                return Long.parseLong(parser.getText());
            } catch (NumberFormatException overflow) {
                throw new IOException("long overflow", overflow);
            }
        }
    }
}
