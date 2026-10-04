package io.hyperraft.control.operation;

import io.hyperraft.control.file.AtomicControlFile;
import io.hyperraft.control.node.ControlMetadataFailure;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.zip.CRC32C;

/**
 * Atomic bounded admission receipts for one single-instance Control process.
 *
 * <p>The process also holds the sibling Node intent directory lock. A receipt
 * is published before an operation enters the worker lane. After restart its
 * status is conservatively INDETERMINATE; no Raft state is inferred from the
 * receipt. A failed publication poisons this adapter until reopening.
 */
public final class FileOperationAdmissionStore implements OperationAdmissionStore {
    private static final int MAGIC = 0x48524f50;
    private static final int VERSION = 1;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_TEXT = 256;
    private final ClusterId clusterId;
    private final int maxAdmissions;
    private final AtomicControlFile file;
    private boolean poisoned;

    public FileOperationAdmissionStore(Path directory, ClusterId clusterId,
                                       int maxAdmissions) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId");
        this.file = new AtomicControlFile(
                Objects.requireNonNull(directory, "directory").toAbsolutePath(),
                "operation-admissions.bin");
        if (maxAdmissions < 1 || maxAdmissions > 4096) {
            throw new IllegalArgumentException("maxAdmissions");
        }
        this.maxAdmissions = maxAdmissions;
    }

    @Override
    public synchronized List<StoredAdmission> load() {
        checkHealthy();
        try {
            byte[] raw = file.read(MAX_BYTES);
            if (raw == null) {
                return List.of();
            }
            if (raw.length < 22) {
                throw corrupt();
            }
            CRC32C checksum = new CRC32C();
            checksum.update(raw, 0, raw.length - Integer.BYTES);
            int stored = ByteBuffer.wrap(raw, raw.length - Integer.BYTES,
                    Integer.BYTES).order(ByteOrder.BIG_ENDIAN).getInt();
            if ((int) checksum.getValue() != stored) {
                throw corrupt();
            }
            ByteBuffer bytes = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
            if (bytes.getInt() != MAGIC || bytes.getInt() != VERSION
                    || !clusterId.value().equals(readText(bytes))) {
                throw corrupt();
            }
            int count = bytes.getInt();
            if (count < 0 || count > maxAdmissions) {
                throw corrupt();
            }
            List<StoredAdmission> admissions = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                OperationId id = new OperationId(new UUID(
                        bytes.getLong(), bytes.getLong()));
                OperationType type = OperationType.valueOf(readText(bytes));
                ControlResource resource = readResource(bytes);
                String principal = readText(bytes);
                String key = readText(bytes);
                byte[] fingerprint = new byte[32];
                bytes.get(fingerprint);
                Instant submitted = Instant.ofEpochSecond(bytes.getLong(), bytes.getInt());
                admissions.add(new StoredAdmission(id, type, resource, principal,
                        key, HexFormat.of().formatHex(fingerprint), submitted));
            }
            if (bytes.position() != raw.length - Integer.BYTES) {
                throw corrupt();
            }
            return List.copyOf(admissions);
        } catch (IOException | IllegalArgumentException
                 | java.nio.BufferUnderflowException failure) {
            throw new ControlMetadataFailure("CORRUPT_CONTROL_OPERATION", failure);
        }
    }

    @Override
    public synchronized void save(List<StoredAdmission> admissions) {
        checkHealthy();
        Objects.requireNonNull(admissions, "admissions");
        if (admissions.size() > maxAdmissions) {
            throw new IllegalArgumentException("too many Control operations");
        }
        byte[] cluster = text(clusterId.value());
        int length = Integer.BYTES * 4 + Short.BYTES + cluster.length;
        for (StoredAdmission admission : admissions) {
            if (!clusterId.equals(admission.resource().clusterId())) {
                throw new IllegalArgumentException("cross-Cluster Control admission");
            }
            int resourceLength = admission.resource() instanceof ControlResource.Cluster
                    ? 0 : Short.BYTES + text(resourceId(admission.resource())).length;
            int entryLength = Long.BYTES * 3 + Integer.BYTES
                    + Short.BYTES * 3 + Byte.BYTES + 32
                    + text(admission.type().name()).length + resourceLength
                    + text(admission.principalId()).length
                    + text(admission.key()).length;
            length = Math.addExact(length, entryLength);
        }
        if (length > MAX_BYTES) {
            throw new IllegalArgumentException("Control admission file bound");
        }
        ByteBuffer bytes = ByteBuffer.allocate(length).order(ByteOrder.BIG_ENDIAN);
        bytes.putInt(MAGIC).putInt(VERSION);
        putText(bytes, cluster);
        bytes.putInt(admissions.size());
        for (StoredAdmission admission : admissions) {
            UUID id = admission.id().value();
            bytes.putLong(id.getMostSignificantBits())
                    .putLong(id.getLeastSignificantBits());
            putText(bytes, text(admission.type().name()));
            putResource(bytes, admission.resource());
            putText(bytes, text(admission.principalId()));
            putText(bytes, text(admission.key()));
            bytes.put(HexFormat.of().parseHex(admission.fingerprintHash()));
            bytes.putLong(admission.submittedAt().getEpochSecond())
                    .putInt(admission.submittedAt().getNano());
        }
        CRC32C checksum = new CRC32C();
        checksum.update(bytes.array(), 0, bytes.position());
        bytes.putInt((int) checksum.getValue());
        if (bytes.position() != length) {
            throw new IllegalStateException("Control admission length mismatch");
        }
        try {
            file.replace(bytes.array());
        } catch (IOException failure) {
            poisoned = true;
            throw new ControlMetadataFailure("Unable to publish Control admission", failure);
        }
    }

    private ControlResource readResource(ByteBuffer bytes) {
        int kind = Byte.toUnsignedInt(bytes.get());
        return switch (kind) {
            case 1 -> new ControlResource.Cluster(clusterId);
            case 2 -> new ControlResource.Node(clusterId,
                    new NodeId(readText(bytes)));
            case 3 -> new ControlResource.Group(clusterId,
                    new GroupId(readText(bytes)));
            default -> throw corrupt();
        };
    }

    private static void putResource(ByteBuffer bytes, ControlResource resource) {
        if (resource instanceof ControlResource.Cluster) {
            bytes.put((byte) 1);
        } else if (resource instanceof ControlResource.Node node) {
            bytes.put((byte) 2);
            putText(bytes, text(node.nodeId().value()));
        } else if (resource instanceof ControlResource.Group group) {
            bytes.put((byte) 3);
            putText(bytes, text(group.groupId().value()));
        } else {
            throw new IllegalArgumentException("unknown Control resource");
        }
    }

    private static String resourceId(ControlResource resource) {
        return switch (resource) {
            case ControlResource.Cluster ignored -> "-";
            case ControlResource.Node node -> node.nodeId().value();
            case ControlResource.Group group -> group.groupId().value();
        };
    }

    private static String readText(ByteBuffer bytes) {
        int length = Short.toUnsignedInt(bytes.getShort());
        if (length < 1 || length > MAX_TEXT || length > bytes.remaining()) {
            throw corrupt();
        }
        byte[] raw = new byte[length];
        bytes.get(raw);
        return new String(raw, StandardCharsets.UTF_8);
    }

    private static byte[] text(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > MAX_TEXT) {
            throw new IllegalArgumentException("invalid Control text");
        }
        return bytes;
    }

    private static void putText(ByteBuffer bytes, byte[] raw) {
        bytes.putShort((short) raw.length).put(raw);
    }

    private static ControlMetadataFailure corrupt() {
        return new ControlMetadataFailure("CORRUPT_CONTROL_OPERATION");
    }

    private void checkHealthy() {
        if (poisoned) {
            throw new ControlMetadataFailure(
                    "Control admission store requires recovery");
        }
    }
}
