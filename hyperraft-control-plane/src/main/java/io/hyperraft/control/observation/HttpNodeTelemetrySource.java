package io.hyperraft.control.observation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/**
 * Reads fixed deployment-configured Server exporter origins without redirects.
 *
 * <p>One probe has a three-second total network budget and two MiB per response.
 * TLS uses the JVM trust store and hostname verification. Connections are closed
 * in the calling bounded HTTP worker; this adapter creates no thread or pool.
 */
public final class HttpNodeTelemetrySource {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    private final String clusterId;
    private final Map<NodeId, URI> origins;
    private final ObjectMapper json = new ObjectMapper();

    public HttpNodeTelemetrySource(ClusterId clusterId, Map<NodeId, URI> origins) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId").value();
        origins.values().forEach(HttpNodeTelemetrySource::validateOrigin);
        this.origins = Map.copyOf(origins);
    }

    public NodeTelemetry read(NodeId nodeId) {
        URI origin = origins.get(nodeId);
        if (origin == null) {
            return NodeTelemetry.unavailable(nodeId.value(), NodeTelemetry.Availability.NOT_CONFIGURED);
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        try {
            JsonNode diagnostics = json.readTree(fetch(origin.resolve("/diagnostics"), deadline));
            if (diagnostics == null || !diagnostics.isObject()
                    || !clusterId.equals(diagnostics.path("clusterId").asText())
                    || !nodeId.value().equals(diagnostics.path("nodeId").asText())) {
                throw new IllegalArgumentException("diagnostic identity");
            }
            ObservationHealth health = ObservationHealth.valueOf(diagnostics.path("health").asText());
            List<NodeTelemetry.Group> groups = groups(diagnostics.path("groups"));
            var samples = PrometheusSamples.parse(new String(
                    fetch(origin.resolve("/metrics"), deadline), StandardCharsets.UTF_8), clusterId, nodeId.value());
            return new NodeTelemetry(nodeId.value(), Instant.now().toString(),
                    NodeTelemetry.Availability.AVAILABLE, health, groups,
                    samples.metrics(), samples.truncated());
        } catch (ResponseTooLarge large) {
            return NodeTelemetry.unavailable(nodeId.value(), NodeTelemetry.Availability.TOO_LARGE);
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            return NodeTelemetry.unavailable(nodeId.value(), NodeTelemetry.Availability.INVALID_RESPONSE);
        } catch (IOException unavailable) {
            return NodeTelemetry.unavailable(nodeId.value(), NodeTelemetry.Availability.UNAVAILABLE);
        }
    }

    static void validateOrigin(URI origin) {
        if (origin == null || !Set.of("http", "https").contains(origin.getScheme())
                || origin.getHost() == null || origin.getRawUserInfo() != null
                || origin.getRawQuery() != null || origin.getRawFragment() != null
                || !(origin.getPath().isEmpty() || origin.getPath().equals("/"))) {
            throw new IllegalArgumentException("telemetry requires a fixed HTTP(S) origin");
        }
    }

    private static byte[] fetch(URI uri, long deadline) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(remainingMillis(deadline));
        connection.setReadTimeout(remainingMillis(deadline));
        connection.setRequestProperty("Accept", "application/json, text/plain");
        try {
            if (connection.getResponseCode() != 200) {
                throw new IOException("exporter response");
            }
            if (connection.getContentLengthLong() > MAX_BYTES) {
                throw new ResponseTooLarge();
            }
            try (var input = connection.getInputStream(); var output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                while (true) {
                    connection.setReadTimeout(remainingMillis(deadline));
                    int count = input.read(buffer);
                    if (count < 0) {
                        return output.toByteArray();
                    }
                    if (output.size() + count > MAX_BYTES) {
                        throw new ResponseTooLarge();
                    }
                    output.write(buffer, 0, count);
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    private static int remainingMillis(long deadline) throws IOException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0 || Thread.currentThread().isInterrupted()) {
            throw new IOException("probe deadline");
        }
        return (int) Math.max(1, Math.min(3000, TimeUnit.NANOSECONDS.toMillis(remaining)));
    }

    private static List<NodeTelemetry.Group> groups(JsonNode input) {
        if (!input.isArray() || input.size() > 1024) {
            throw new IllegalArgumentException("diagnostic Group bound");
        }
        List<NodeTelemetry.Group> groups = new ArrayList<>();
        for (JsonNode row : input) {
            String id = row.path("groupId").asText();
            String role = row.path("role").asText();
            if (id.isBlank() || id.length() > 256 || !Set.of("LEADER", "FOLLOWER", "LEARNER", "CANDIDATE", "PRE_CANDIDATE").contains(role)
                    || !row.path("term").isIntegralNumber() || !row.path("lastLogIndex").isIntegralNumber()
                    || !row.path("commitIndex").isIntegralNumber() || !row.path("running").isBoolean()
                    || !row.path("failed").isBoolean()
                    || !row.path("term").canConvertToLong() || row.path("term").asLong() < 0
                    || !row.path("lastLogIndex").canConvertToLong() || row.path("lastLogIndex").asLong() < 0
                    || !row.path("commitIndex").canConvertToLong() || row.path("commitIndex").asLong() < 0
                    || !(row.path("leaderId").isNull() || row.path("leaderId").isTextual())
                    || row.path("leaderId").asText().length() > 256) {
                throw new IllegalArgumentException("diagnostic Group fields");
            }
            groups.add(new NodeTelemetry.Group(id, role,
                    row.path("leaderId").isNull() ? null : row.path("leaderId").asText(),
                    row.path("term").asLong(), row.path("lastLogIndex").asLong(),
                    row.path("commitIndex").asLong(), row.path("running").asBoolean(), row.path("failed").asBoolean()));
        }
        return List.copyOf(groups);
    }

    private static final class ResponseTooLarge extends IOException {}
}
