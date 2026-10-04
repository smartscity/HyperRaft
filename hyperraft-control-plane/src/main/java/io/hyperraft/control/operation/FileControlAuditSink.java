package io.hyperraft.control.operation;

import io.hyperraft.control.file.AtomicControlFile;
import io.hyperraft.control.node.ControlMetadataFailure;
import io.hyperraft.control.security.ControlResource;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.Objects;

/**
 * Forced bounded local security audit journal for one Control process.
 *
 * <p>The caller holds the metadata directory's exclusive process lock.
 * Records contain no credential, payload, or exception text. The current
 * journal and one rotated predecessor are retained; the retention bound is
 * explicit rather than allowing an unbounded local file. A write failure
 * poisons the sink and prevents another record from being accepted.
 */
public final class FileControlAuditSink implements ControlAuditSink, AutoCloseable {
    private final Path directory;
    private final Path current;
    private final Path previous;
    private final long maxBytes;
    private FileChannel channel;
    private boolean poisoned;
    private boolean closed;

    public FileControlAuditSink(Path directory, long maxBytes) {
        this.directory = Objects.requireNonNull(directory, "directory")
                .toAbsolutePath();
        this.current = this.directory.resolve("control-audit.log");
        this.previous = this.directory.resolve("control-audit.log.1");
        if (maxBytes < 1024 || maxBytes > 1024L * 1024L * 1024L) {
            throw new IllegalArgumentException("audit retention bound");
        }
        this.maxBytes = maxBytes;
        try {
            Files.createDirectories(this.directory);
            channel = open();
        } catch (IOException failure) {
            throw new ControlMetadataFailure("Unable to open Control audit", failure);
        }
    }

    @Override
    public synchronized void record(ControlAuditEvent event) {
        Objects.requireNonNull(event, "event");
        checkOpen();
        byte[] encoded = encode(event);
        if (encoded.length > maxBytes) {
            throw new ControlMetadataFailure("Control audit event exceeds retention bound");
        }
        try {
            if (channel.size() + encoded.length > maxBytes) {
                rotate();
            }
            ByteBuffer data = ByteBuffer.wrap(encoded);
            while (data.hasRemaining()) {
                channel.write(data);
            }
            channel.force(true);
        } catch (IOException failure) {
            poisoned = true;
            throw new ControlMetadataFailure("Unable to publish Control audit", failure);
        }
    }

    private void rotate() throws IOException {
        channel.force(true);
        channel.close();
        Files.move(current, previous, StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        AtomicControlFile.forceDirectory(directory);
        channel = open();
        AtomicControlFile.forceDirectory(directory);
    }

    private FileChannel open() throws IOException {
        return FileChannel.open(current, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.APPEND);
    }

    private static byte[] encode(ControlAuditEvent event) {
        ControlResource resource = event.resource();
        String kind;
        String id;
        switch (resource) {
            case ControlResource.Cluster ignored -> {
                kind = "CLUSTER";
                id = resource.clusterId().value();
            }
            case ControlResource.Node node -> {
                kind = "NODE";
                id = node.nodeId().value();
            }
            case ControlResource.Group group -> {
                kind = "GROUP";
                id = group.groupId().value();
            }
        }
        String line = event.at() + "\t" + safe(event.principalId()) + "\t"
                + event.permission().name() + "\t"
                + safe(resource.clusterId().value()) + "\t" + kind + "\t"
                + safe(id) + "\t" + event.operationId().value() + "\t"
                + event.outcome().name() + "\n";
        return line.getBytes(StandardCharsets.UTF_8);
    }

    private static String safe(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                value.getBytes(StandardCharsets.UTF_8));
    }

    private void checkOpen() {
        if (closed || poisoned) {
            throw new ControlMetadataFailure(closed
                    ? "Control audit sink stopped" : "Control audit sink requires recovery");
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            channel.close();
        } catch (IOException failure) {
            throw new ControlMetadataFailure("Unable to close Control audit", failure);
        }
    }
}
