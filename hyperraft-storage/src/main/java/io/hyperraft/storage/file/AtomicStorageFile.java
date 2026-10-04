package io.hyperraft.storage.file;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.function.LongConsumer;

/**
 * Durable replacement boundary: force temporary file, atomic rename, force
 * directory.
 */
public final class AtomicStorageFile {
    private final Path path;
    private final LongConsumer forceObserver;
    private final LongConsumer writeObserver;

    public AtomicStorageFile(Path path) {
        this.path = Objects.requireNonNull(path, "path");
        this.forceObserver = null;
        this.writeObserver = null;
    }

    /**
     * Opens an optional, non-authoritative physical I/O observation boundary.
     */
    public AtomicStorageFile(Path path, LongConsumer forceObserver,
                             LongConsumer writeObserver) {
        this.path = Objects.requireNonNull(path, "path");
        this.forceObserver = Objects.requireNonNull(forceObserver, "forceObserver");
        this.writeObserver = Objects.requireNonNull(writeObserver, "writeObserver");
    }

    public boolean exists() {
        return Files.exists(path);
    }

    public byte[] read(int maximum) {
        try {
            if (Files.size(path) > maximum) {
                throw new IllegalStateException("storage file size limit exceeded");
            }
            return Files.readAllBytes(path);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to read " + path, failure);
        }
    }

    public void replace(byte[] contents) {
        Path directory = path.getParent();
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            Files.createDirectories(directory);
            try (FileChannel channel =
                    FileChannel.open(
                            temporary,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING,
                            StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(contents);
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                observe(writeObserver, contents.length);
                long started = forceObserver == null ? 0 : System.nanoTime();
                channel.force(true);
                if (forceObserver != null) {
                    observe(forceObserver, System.nanoTime() - started);
                }
            }
            Files.move(
                    temporary,
                    path,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
                long started = forceObserver == null ? 0 : System.nanoTime();
                channel.force(true);
                if (forceObserver != null) {
                    observe(forceObserver, System.nanoTime() - started);
                }
            }
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to persist " + path, failure);
        }
    }

    private static void observe(LongConsumer observer, long value) {
        if (observer == null) {
            return;
        }
        try {
            observer.accept(value);
        } catch (RuntimeException ignored) {
            // A telemetry callback cannot change a completed storage operation.
        }
    }
}
