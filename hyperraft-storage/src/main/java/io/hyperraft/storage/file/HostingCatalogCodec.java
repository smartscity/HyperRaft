package io.hyperraft.storage.file;

import io.hyperraft.core.governance.HostingMutation;
import io.hyperraft.core.governance.HostingVersion;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.CRC32C;

/**
 * Owns exact v1/v2 catalog bytes, bounds, identity checks and CRC32C validation.
 *
 * <p>Encoding completes before file publication. The v2 attribution has fixed
 * size, so reserving its record also reserves the later cleanup completion.
 * This codec performs no I/O and cannot publish an in-memory hosting change.
 */
final class HostingCatalogCodec {
    static final int MAGIC = 0x48524843;
    static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MUTATION_BYTES = 4 * 16 + 8 + 32 + 1 + 1 + 8;

    private HostingCatalogCodec() {}

    static byte[] encode(HostingCatalogImage image) {
        int maximumText = image.formatVersion() == 1 ? 512 : 1024;
        var ordered = new TreeMap<String, HostingCatalogRecord>();
        image.records().forEach((group, record) -> ordered.put(group.value(), record));
        int size = 16;
        if (image.formatVersion() == 2) {
            size = Math.addExact(size, textSize(image.clusterId().value(), maximumText)
                    + textSize(image.nodeId().value(), maximumText) + 16 + 8);
        }
        for (var entry : ordered.entrySet()) {
            size = Math.addExact(size, textSize(entry.getKey(), maximumText) + 2 + 8 + 8);
            var record = entry.getValue();
            for (NodeId node : record.seed().participants()) {
                size = Math.addExact(size, textSize(node.value(), maximumText));
            }
            if (image.formatVersion() == 2) {
                size = Math.addExact(size, 10 + (record.lastMutation() == null ? 0 : MUTATION_BYTES));
            }
        }
        if (size > MAX_BYTES) {
            throw new HostingCatalogFailure(HostingCatalogFailure.Reason.CAPACITY_EXCEEDED);
        }
        ByteBuffer bytes = ByteBuffer.allocate(size);
        bytes.putInt(MAGIC).putInt(image.formatVersion());
        if (image.formatVersion() == 2) {
            putText(bytes, image.clusterId().value(), maximumText);
            putText(bytes, image.nodeId().value(), maximumText);
            uuid(bytes, image.version().catalogEpoch());
            bytes.putLong(image.version().catalogRevision());
        }
        bytes.putInt(ordered.size());
        for (var entry : ordered.entrySet()) {
            putText(bytes, entry.getKey(), maximumText);
            var record = entry.getValue();
            bytes.put((byte) (record.active() ? 1 : 0)).put((byte) (record.typed() ? 1 : 0));
            bytes.putLong(record.configurationLogIndex());
            nodes(bytes, record.seed().voters(), maximumText);
            nodes(bytes, record.seed().learners(), maximumText);
            if (image.formatVersion() == 2) {
                bytes.put((byte) (record.genesisVerified() ? 1 : 0));
                bytes.putLong(record.admissionAfterConfigurationIndex());
                bytes.put((byte) (record.lastMutation() == null ? 0 : 1));
                if (record.lastMutation() != null) {
                    mutation(bytes, record.lastMutation());
                }
            }
        }
        CRC32C crc = new CRC32C();
        crc.update(bytes.array(), 0, bytes.position());
        bytes.putInt((int) crc.getValue());
        if (bytes.hasRemaining()) {
            throw new IllegalStateException("hosting image size calculation mismatch");
        }
        return bytes.array();
    }

    static HostingCatalogImage decode(byte[] image, NodeId expectedNode) {
        if (image.length < 16 || image.length > MAX_BYTES) {
            throw new IllegalStateException("invalid hosting catalog length");
        }
        CRC32C crc = new CRC32C();
        crc.update(image, 0, image.length - 4);
        if ((int) crc.getValue() != ByteBuffer.wrap(image, image.length - 4, 4).getInt()) {
            throw new IllegalStateException("hosting catalog checksum mismatch");
        }
        ByteBuffer bytes = ByteBuffer.wrap(image, 0, image.length - 4);
        try {
            if (bytes.getInt() != MAGIC) {
                throw new IllegalStateException("hosting catalog magic mismatch");
            }
            int format = bytes.getInt();
            if (format != 1 && format != 2) {
                throw new IllegalStateException("unsupported hosting catalog version");
            }
            int maximumText = format == 1 ? 512 : 1024;
            ClusterId cluster = format == 2 ? new ClusterId(text(bytes, maximumText)) : null;
            NodeId node = format == 2 ? new NodeId(text(bytes, maximumText)) : expectedNode;
            HostingVersion version = format == 2 ? new HostingVersion(uuid(bytes), bytes.getLong()) : null;
            if (!expectedNode.equals(node)) {
                throw new IllegalStateException("hosting catalog Node identity mismatch");
            }
            int count = count(bytes, HostingCatalogImage.MAX_GROUPS);
            Map<GroupId, HostingCatalogRecord> records = new HashMap<>();
            for (int index = 0; index < count; index++) {
                GroupId group = new GroupId(text(bytes, maximumText));
                boolean active = flag(bytes);
                boolean typed = flag(bytes);
                long configurationIndex = bytes.getLong();
                var seed = new GroupMembershipConfig(nodes(bytes, maximumText), nodes(bytes, maximumText));
                boolean genesisVerified = format == 2 && flag(bytes);
                long admissionFloor = format == 2 ? bytes.getLong() : -1;
                var mutation = format == 2 && flag(bytes) ? mutation(bytes) : null;
                if (records.put(group, new HostingCatalogRecord(active, typed, seed,
                        configurationIndex, mutation, genesisVerified, admissionFloor)) != null) {
                    throw new IllegalStateException("duplicate hosting Group");
                }
            }
            if (bytes.hasRemaining()) {
                throw new IllegalStateException("trailing hosting catalog bytes");
            }
            return new HostingCatalogImage(format, cluster, node, version, records);
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("invalid hosting catalog", invalid);
        }
    }

    private static void mutation(ByteBuffer bytes, HostingMutation mutation) {
        uuid(bytes, mutation.authorityId());
        uuid(bytes, mutation.operationId());
        uuid(bytes, mutation.stepId());
        uuid(bytes, mutation.issuerIncarnation());
        bytes.putLong(mutation.issuerSequence()).put(HexFormat.of().parseHex(mutation.inputDigest()));
        bytes.put((byte) (mutation.action() == HostingMutation.Action.ENSURE ? 1 : 2));
        bytes.put(switch (mutation.effect()) {
            case HOSTED -> (byte) 1;
            case TOMBSTONED -> (byte) 2;
            case CLEANED -> (byte) 3;
        }).putLong(mutation.publishedRevision());
    }

    private static HostingMutation mutation(ByteBuffer bytes) {
        UUID authority = uuid(bytes);
        UUID operation = uuid(bytes);
        UUID step = uuid(bytes);
        UUID incarnation = uuid(bytes);
        long sequence = bytes.getLong();
        byte[] digest = new byte[32];
        bytes.get(digest);
        var action = switch (bytes.get()) {
            case 1 -> HostingMutation.Action.ENSURE;
            case 2 -> HostingMutation.Action.DESTROY;
            default -> throw new IllegalArgumentException("invalid hosting action");
        };
        var effect = switch (bytes.get()) {
            case 1 -> HostingMutation.Effect.HOSTED;
            case 2 -> HostingMutation.Effect.TOMBSTONED;
            case 3 -> HostingMutation.Effect.CLEANED;
            default -> throw new IllegalArgumentException("invalid hosting effect");
        };
        return new HostingMutation(authority, operation, step, incarnation, sequence,
                HexFormat.of().formatHex(digest), action, effect, bytes.getLong());
    }

    private static void uuid(ByteBuffer bytes, UUID value) {
        bytes.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits());
    }

    private static UUID uuid(ByteBuffer bytes) {
        return new UUID(bytes.getLong(), bytes.getLong());
    }

    private static boolean flag(ByteBuffer bytes) {
        return switch (bytes.get()) {
            case 0 -> false;
            case 1 -> true;
            default -> throw new IllegalArgumentException("invalid hosting flag");
        };
    }

    private static int count(ByteBuffer bytes, int maximum) {
        int count = bytes.getInt();
        if (count < 0 || count > maximum) {
            throw new IllegalArgumentException("invalid hosting count");
        }
        return count;
    }

    private static int textSize(String value, int maximum) {
        io.hyperraft.core.governance.CanonicalGovernanceEncoding.identity(value);
        int length = value.getBytes(StandardCharsets.UTF_8).length;
        if (length > maximum) {
            throw new IllegalArgumentException("hosting identity too long");
        }
        return 4 + length;
    }

    private static void putText(ByteBuffer bytes, String value, int maximum) {
        textSize(value, maximum);
        byte[] text = value.getBytes(StandardCharsets.UTF_8);
        bytes.putInt(text.length).put(text);
    }

    private static String text(ByteBuffer bytes, int maximum) {
        int length = count(bytes, maximum);
        if (length == 0 || length > bytes.remaining()) {
            throw new IllegalArgumentException("invalid hosting identity length");
        }
        ByteBuffer encoded = bytes.slice();
        encoded.limit(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(encoded).toString();
            io.hyperraft.core.governance.CanonicalGovernanceEncoding.identity(value);
            bytes.position(bytes.position() + length);
            return value;
        } catch (CharacterCodingException invalid) {
            throw new IllegalArgumentException("malformed hosting identity", invalid);
        }
    }

    private static void nodes(ByteBuffer bytes, Set<NodeId> nodes, int maximumText) {
        if (nodes.size() > HostingCatalogImage.MAX_GROUPS) {
            throw new IllegalArgumentException("too many hosting members");
        }
        bytes.putInt(nodes.size());
        nodes.stream().map(NodeId::value).sorted().forEach(node -> putText(bytes, node, maximumText));
    }

    private static Set<NodeId> nodes(ByteBuffer bytes, int maximumText) {
        int count = count(bytes, HostingCatalogImage.MAX_GROUPS);
        Set<NodeId> nodes = new HashSet<>();
        for (int index = 0; index < count; index++) {
            if (!nodes.add(new NodeId(text(bytes, maximumText)))) {
                throw new IllegalArgumentException("duplicate hosting member");
            }
        }
        return Set.copyOf(nodes);
    }
}
