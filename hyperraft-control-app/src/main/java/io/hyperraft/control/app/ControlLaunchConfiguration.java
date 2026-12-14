package io.hyperraft.control.app;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.control.api.GovernanceConfig;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Deployment input for a standalone, single-Cluster Control process.
 *
 * <p>Secret values are referenced by environment-variable name and never
 * appear in this configuration image. Runtime state and Raft Membership do
 * not belong here; the Group list is a deployment-supplied inventory claim.
 */
public record ControlLaunchConfiguration(String clusterId, List<NodeSpec> nodes,
                                         List<String> groups,
                                         boolean completeGroupInventory,
                                         AeronSpec aeron, EndpointSpec reply,
                                         EndpointSpec listen, TlsSpec tls,
                                         String metadataDirectory,
                                         List<KeyGrantSpec> keys,
                                         Map<String, String> telemetryOrigins,
                                         GovernanceConfig governance) {
    private static final int MAX_CONFIG_BYTES = 128 * 1024;

    public ControlLaunchConfiguration {
        Objects.requireNonNull(clusterId, "clusterId");
        nodes = List.copyOf(Objects.requireNonNull(nodes, "nodes"));
        groups = List.copyOf(Objects.requireNonNull(groups, "groups"));
        Objects.requireNonNull(aeron, "aeron");
        Objects.requireNonNull(reply, "reply");
        Objects.requireNonNull(listen, "listen");
        Objects.requireNonNull(tls, "tls");
        Objects.requireNonNull(metadataDirectory, "metadataDirectory");
        keys = List.copyOf(Objects.requireNonNull(keys, "keys"));
        telemetryOrigins = telemetryOrigins == null ? Map.of() : Map.copyOf(telemetryOrigins);
        var nodeIds = nodes.stream().map(NodeSpec::id).collect(Collectors.toSet());
        if (!nodeIds.containsAll(telemetryOrigins.keySet())) {
            throw new IllegalArgumentException("unknown telemetry Node");
        }
        if (nodes.isEmpty() || nodes.size() > 10_000 || groups.isEmpty()
                || groups.size() > 10_000 || keys.isEmpty() || keys.size() > 256) {
            throw new IllegalArgumentException("Control inventory bound");
        }
        if (governance != null && governance.multiCenter() != null) {
            var groupIds = groups.stream().map(GroupId::new).collect(Collectors.toSet());
            if (nodeIds.size() != nodes.size() || groupIds.size() != groups.size()) {
                throw new IllegalArgumentException("duplicate multi-center inventory identity");
            }
            governance.multiCenter().topology().validateInventory(
                    nodeIds.stream().map(NodeId::new).collect(Collectors.toSet()),
                    groupIds, completeGroupInventory);
        }
    }

    /**
     * Preserves the original deployment constructor with no exporter endpoints.
     */
    public ControlLaunchConfiguration(String clusterId, List<NodeSpec> nodes, List<String> groups,
                                      boolean completeGroupInventory, AeronSpec aeron,
                                      EndpointSpec reply, EndpointSpec listen, TlsSpec tls,
                                      String metadataDirectory, List<KeyGrantSpec> keys) {
        this(clusterId, nodes, groups, completeGroupInventory, aeron, reply, listen,
                tls, metadataDirectory, keys, Map.of(), null);
    }

    public ControlLaunchConfiguration(String clusterId, List<NodeSpec> nodes, List<String> groups,
                                      boolean completeGroupInventory, AeronSpec aeron,
                                      EndpointSpec reply, EndpointSpec listen, TlsSpec tls,
                                      String metadataDirectory, List<KeyGrantSpec> keys,
                                      Map<String, String> telemetryOrigins) {
        this(clusterId, nodes, groups, completeGroupInventory, aeron, reply, listen,
                tls, metadataDirectory, keys, telemetryOrigins, null);
    }

    public static ControlLaunchConfiguration load(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        byte[] raw;
        try (InputStream input = Files.newInputStream(path)) {
            raw = input.readNBytes(MAX_CONFIG_BYTES + 1);
        }
        if (raw.length < 2 || raw.length > MAX_CONFIG_BYTES) {
            throw new IllegalArgumentException("Control configuration size");
        }
        return new ObjectMapper()
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(raw, ControlLaunchConfiguration.class);
    }

    public record NodeSpec(String id, String host, int port) {}

    public record EndpointSpec(String host, int port) {}

    public record AeronSpec(String directory, int peerStreamId,
                            int outboundCapacity, long sendTimeoutMillis,
                            int maxPending) {}

    public record TlsSpec(String keyStore, String passwordEnvironment) {}

    public record KeyGrantSpec(String principalId, String role, String scopeKind,
                               String scopeId, String credentialEnvironment) {}
}
