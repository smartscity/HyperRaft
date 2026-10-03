package io.hyperraft.spring.boot;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;

/**
 * Maps Aeron settings and resolves a node-specific default driver directory.
 */
final class AeronPropertiesMapper {
    AeronTransportConfig map(HyperRaftProperties properties, NodeId localId) {
        String provider = properties.getTransport().getProvider();
        if (!"aeron".equals(provider)) {
            throw new IllegalArgumentException("unsupported transport provider: " + provider);
        }
        String directory = properties.getTransport().getAeronDirectory();
        if (directory == null || directory.isBlank()) {
            String safeNodeId =
                    Base64.getUrlEncoder()
                            .withoutPadding()
                            .encodeToString(localId.value().getBytes(StandardCharsets.UTF_8));
            directory =
                    Path.of(properties.getStorage().getDirectory(), ".aeron", safeNodeId)
                            .toString();
        }
        return new AeronTransportConfig(
                directory,
                properties.getTransport().getPeerStreamId(),
                properties.getTransport().getOutboundCapacity(),
                properties.getTransport().getSendTimeoutMillis(),
                properties.getTransport().isEmbeddedDriver());
    }
}
