package io.hyperraft.storage.file;

import lombok.RequiredArgsConstructor;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * Durable replacement boundary: force temporary file, atomic rename, force
 * directory.
 */
@RequiredArgsConstructor
public final class AtomicStorageFile {
    private final Path path;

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
            throw new IllegalStateException("unable to read " + path, failure);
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
                channel.force(true);
            }
            Files.move(
                    temporary,
                    path,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
                channel.force(true);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("unable to persist " + path, failure);
        }
    }
}
