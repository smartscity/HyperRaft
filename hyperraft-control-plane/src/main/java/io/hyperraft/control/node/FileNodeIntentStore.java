package io.hyperraft.control.node;

import io.hyperraft.control.placement.NodePlacementState;
import io.hyperraft.control.file.AtomicControlFile;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.zip.CRC32C;

/**
 * Single-process durable desired DRAINING state for configured Nodes.
 *
 * <p>A process lock prevents two Control instances from writing the same
 * directory. Each change publishes one small versioned, checksummed image by
 * forced temporary file, same-directory atomic rename, and directory force.
 * The old or new complete image is authoritative after a crash; a stray temp
 * file is ignored. Actual Replica and Membership state is never stored here.
 */
public final class FileNodeIntentStore implements NodeIntentStore {
    private static final int MAGIC = 0x48524e49;
    private static final int VERSION = 1;
    private static final int MAX_NODES = 10_000;
    private static final int MAX_ID_BYTES = 256;
    private static final int MAX_FILE_BYTES = 16 + MAX_ID_BYTES
            + MAX_NODES * (Short.BYTES + MAX_ID_BYTES) + Integer.BYTES;

    private final ClusterId clusterId;
    private final Set<NodeId> configured;
    private final AtomicControlFile file;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private Set<NodeId> draining;
    private boolean closed;
    private boolean poisoned;

    public FileNodeIntentStore(Path directory, ClusterId clusterId,
                               Set<NodeId> configured) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(configured, "configured");
        if (configured.isEmpty() || configured.size() > MAX_NODES) {
            throw new IllegalArgumentException("invalid Node inventory bound");
        }
        this.configured = Set.copyOf(configured);
        Path root = directory.toAbsolutePath();
        file = new AtomicControlFile(root, "node-intents.bin");
        FileChannel channel = null;
        FileLock acquired = null;
        try {
            Files.createDirectories(root);
            AtomicControlFile.forceDirectory(root.getParent());
            channel = FileChannel.open(root.resolve("control.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            acquired = channel.tryLock();
            if (acquired == null) {
                throw new ControlMetadataFailure("Control intent directory already in use");
            }
            lockChannel = channel;
            lock = acquired;
            draining = read();
        } catch (IOException | RuntimeException failure) {
            try {
                if (acquired != null) {
                    acquired.release();
                }
                if (channel != null) {
                    channel.close();
                }
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            if (failure instanceof ControlMetadataFailure typed) {
                throw typed;
            }
            throw new ControlMetadataFailure("Unable to open Control intent store", failure);
        }
    }

    @Override
    public synchronized NodePlacementState state(NodeId nodeId) {
        checkNode(nodeId);
        return draining.contains(nodeId) ? NodePlacementState.DRAINING
                : NodePlacementState.ACTIVE;
    }

    @Override
    public synchronized Set<NodeId> drainingNodes() {
        checkOpen();
        return draining;
    }

    @Override
    public synchronized void markDraining(NodeId nodeId) {
        checkNode(nodeId);
        if (draining.contains(nodeId)) {
            return;
        }
        Set<NodeId> after = new HashSet<>(draining);
        after.add(nodeId);
        write(after);
        draining = Set.copyOf(after);
    }

    @Override
    public synchronized void clearDraining(NodeId nodeId) {
        checkNode(nodeId);
        if (!draining.contains(nodeId)) {
            return;
        }
        Set<NodeId> after = new HashSet<>(draining);
        after.remove(nodeId);
        write(after);
        draining = Set.copyOf(after);
    }

    private Set<NodeId> read() {
        try {
            byte[] raw = file.read(MAX_FILE_BYTES);
            if (raw == null) {
                return Set.of();
            }
            if (raw.length < 18) {
                throw new ControlMetadataFailure("CORRUPT_CONTROL_INTENT: length");
            }
            ByteBuffer bytes = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
            if (bytes.getInt() != MAGIC || bytes.getInt() != VERSION) {
                throw new ControlMetadataFailure("CORRUPT_CONTROL_INTENT: format");
            }
            String storedCluster = readText(bytes);
            if (!clusterId.value().equals(storedCluster)) {
                throw new ControlMetadataFailure("CORRUPT_CONTROL_INTENT: Cluster mismatch");
            }
            int count = bytes.getInt();
            if (count < 0 || count > configured.size()
                    || count > MAX_NODES) {
                throw new ControlMetadataFailure("CORRUPT_CONTROL_INTENT: count");
            }
            Set<NodeId> result = new HashSet<>();
            for (int index = 0; index < count; index++) {
                NodeId node = new NodeId(readText(bytes));
                if (!configured.contains(node) || !result.add(node)) {
                    throw new ControlMetadataFailure("CORRUPT_CONTROL_INTENT: Node");
                }
            }
            if (bytes.remaining() != Integer.BYTES) {
                throw new ControlMetadataFailure("CORRUPT_CONTROL_INTENT: trailing bytes");
            }
            CRC32C checksum = new CRC32C();
            checksum.update(raw, 0, raw.length - Integer.BYTES);
            if ((int) checksum.getValue() != bytes.getInt()) {
                throw new ControlMetadataFailure("CORRUPT_CONTROL_INTENT: checksum");
            }
            return Set.copyOf(result);
        } catch (IOException | IllegalArgumentException
                 | java.nio.BufferUnderflowException failure) {
            throw new ControlMetadataFailure("CORRUPT_CONTROL_INTENT", failure);
        }
    }

    private void write(Set<NodeId> after) {
        byte[] cluster = text(clusterId.value());
        int length = Integer.BYTES * 4 + Short.BYTES + cluster.length;
        for (NodeId node : after) {
            length = Math.addExact(length, Short.BYTES + text(node.value()).length);
        }
        ByteBuffer bytes = ByteBuffer.allocate(length).order(ByteOrder.BIG_ENDIAN);
        bytes.putInt(MAGIC).putInt(VERSION);
        putText(bytes, cluster);
        bytes.putInt(after.size());
        after.stream().map(NodeId::value).sorted().forEach(node ->
                putText(bytes, text(node)));
        CRC32C checksum = new CRC32C();
        checksum.update(bytes.array(), 0, bytes.position());
        bytes.putInt((int) checksum.getValue());
        bytes.flip();
        try {
            file.replace(bytes.array());
        } catch (IOException failure) {
            poisoned = true;
            throw new ControlMetadataFailure("Unable to publish Control intent", failure);
        }
    }

    private static String readText(ByteBuffer bytes) {
        int length = Short.toUnsignedInt(bytes.getShort());
        if (length < 1 || length > MAX_ID_BYTES || length > bytes.remaining()) {
            throw new ControlMetadataFailure("CORRUPT_CONTROL_INTENT: text length");
        }
        byte[] value = new byte[length];
        bytes.get(value);
        return new String(value, StandardCharsets.UTF_8);
    }

    private static byte[] text(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > MAX_ID_BYTES) {
            throw new IllegalArgumentException("Control identity too long");
        }
        return bytes;
    }

    private static void putText(ByteBuffer out, byte[] value) {
        out.putShort((short) value.length).put(value);
    }

    private void checkNode(NodeId nodeId) {
        checkOpen();
        if (!configured.contains(Objects.requireNonNull(nodeId, "nodeId"))) {
            throw new IllegalArgumentException("Node outside Control inventory");
        }
    }

    private void checkOpen() {
        if (closed || poisoned) {
            throw new ControlMetadataFailure(
                    closed ? "Control intent store stopped"
                            : "Control intent store requires recovery");
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            lock.release();
            lockChannel.close();
        } catch (IOException failure) {
            throw new ControlMetadataFailure("Unable to close Control intent store", failure);
        }
    }
}
