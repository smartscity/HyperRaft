package io.hyperraft.storage.file;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.zip.CRC32C;

/**
 * Durable enrollment marker distinguishing first initialization from missing used storage.
 *
 * <p>The catalog is forced first and this identity second. Once the marker is
 * present, a missing catalog is never initialized from static configuration.
 * Its checksum detects corruption, not rollback or copied disk histories.
 */
record HostingCatalogIdentity(ClusterId cluster, NodeId node, UUID authority, UUID epoch) {
    private static final int MAGIC = 0x48524849;
    static final int MAX_BYTES = 4096;

    HostingCatalogIdentity {
        Objects.requireNonNull(cluster, "cluster");
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(authority, "authority");
        Objects.requireNonNull(epoch, "epoch");
        CanonicalGovernanceEncoding.identity(cluster.value());
        CanonicalGovernanceEncoding.identity(node.value());
    }

    byte[] encode() {
        byte[] clusterBytes = cluster.value().getBytes(StandardCharsets.UTF_8);
        byte[] nodeBytes = node.value().getBytes(StandardCharsets.UTF_8);
        ByteBuffer bytes = ByteBuffer.allocate(52 + clusterBytes.length + nodeBytes.length);
        bytes.putInt(MAGIC).putInt(1);
        bytes.putInt(clusterBytes.length).put(clusterBytes);
        bytes.putInt(nodeBytes.length).put(nodeBytes);
        bytes.putLong(authority.getMostSignificantBits()).putLong(authority.getLeastSignificantBits());
        bytes.putLong(epoch.getMostSignificantBits()).putLong(epoch.getLeastSignificantBits());
        CRC32C crc = new CRC32C();
        crc.update(bytes.array(), 0, bytes.position());
        bytes.putInt((int) crc.getValue());
        return bytes.array();
    }

    static HostingCatalogIdentity decode(byte[] image) {
        if (image.length < 54 || image.length > MAX_BYTES) {
            throw new IllegalStateException("invalid hosting enrollment length");
        }
        CRC32C crc = new CRC32C();
        crc.update(image, 0, image.length - 4);
        if ((int) crc.getValue() != ByteBuffer.wrap(image, image.length - 4, 4).getInt()) {
            throw new IllegalStateException("invalid hosting enrollment checksum");
        }
        try {
            ByteBuffer bytes = ByteBuffer.wrap(image, 0, image.length - 4);
            if (bytes.getInt() != MAGIC || bytes.getInt() != 1) {
                throw new IllegalArgumentException("unknown hosting enrollment version");
            }
            var identity = new HostingCatalogIdentity(new ClusterId(text(bytes)), new NodeId(text(bytes)),
                    new UUID(bytes.getLong(), bytes.getLong()), new UUID(bytes.getLong(), bytes.getLong()));
            if (bytes.hasRemaining()) {
                throw new IllegalArgumentException("trailing hosting enrollment data");
            }
            return identity;
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("invalid hosting enrollment", invalid);
        }
    }

    private static String text(ByteBuffer bytes) {
        int length = bytes.getInt();
        if (length < 1 || length > 1024 || length > bytes.remaining()) {
            throw new IllegalArgumentException("invalid hosting enrollment text length");
        }
        try {
            ByteBuffer part = bytes.slice();
            part.limit(length);
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(part).toString();
            bytes.position(bytes.position() + length);
            return CanonicalGovernanceEncoding.identity(value);
        } catch (java.nio.charset.CharacterCodingException invalid) {
            throw new IllegalArgumentException("invalid hosting enrollment UTF-8", invalid);
        }
    }
}
