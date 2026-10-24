package io.hyperraft.storage.file;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Holds exclusive local ownership of a managed Node's storage until shutdown.
 *
 * <p>The Server releases this lease only after its protocol, I/O and lifecycle
 * workers have stopped. It prevents two local processes from presenting new
 * incarnations over the same storage; it is not a distributed lease or an
 * authorization to duplicate Node identities on different disks.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PRIVATE)
final class NodeStorageLease implements AutoCloseable {
    private final FileChannel channel;

    static NodeStorageLease acquire(Path directory) {
        FileChannel channel = null;
        try {
            Files.createDirectories(directory);
            channel = FileChannel.open(directory.resolve("governance-owner.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock lock = channel.tryLock();
            if (lock == null) {
                throw new IllegalStateException("Node storage already has a governance owner");
            }
            return new NodeStorageLease(channel);
        } catch (IOException | RuntimeException failure) {
            if (channel != null) {
                try {
                    channel.close();
                } catch (IOException closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
            }
            throw new IllegalStateException("cannot acquire Node storage ownership", failure);
        }
    }

    @Override
    public void close() {
        // Closing the owning channel releases its FileLock even if an explicit
        // release would fail. Keep one failure rather than masking it in finally.
        try {
            channel.close();
        } catch (IOException failure) {
            throw new StorageIoFailure("cannot close Node storage ownership", failure);
        }
    }
}
