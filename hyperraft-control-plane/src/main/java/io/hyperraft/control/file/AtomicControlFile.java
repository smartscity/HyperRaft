package io.hyperraft.control.file;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/**
 * Owns forced same-directory atomic publication of one small Control image.
 *
 * <p>Readers see either the old or new complete file after a crash. Callers
 * own format validation and poison themselves after an ambiguous I/O failure.
 */
public final class AtomicControlFile {
    private final Path file;
    private final Path temporary;

    public AtomicControlFile(Path directory, String name) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(name, "name");
        if (name.isBlank() || name.contains("/") || name.contains("\\")) {
            throw new IllegalArgumentException("invalid Control filename");
        }
        file = directory.resolve(name);
        temporary = directory.resolve(name + ".tmp");
    }

    public byte[] read(int maxBytes) throws IOException {
        if (!Files.exists(file)) {
            return null;
        }
        long length = Files.size(file);
        if (length < 1 || length > maxBytes) {
            throw new IOException("invalid Control image size");
        }
        return Files.readAllBytes(file);
    }

    public void replace(byte[] image) throws IOException {
        Objects.requireNonNull(image, "image");
        try (FileChannel channel = FileChannel.open(temporary,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE)) {
            ByteBuffer data = ByteBuffer.wrap(image);
            while (data.hasRemaining()) {
                channel.write(data);
            }
            channel.force(true);
        }
        Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        forceDirectory(file.getParent());
    }

    public static void forceDirectory(Path directory) throws IOException {
        try (FileChannel channel = FileChannel.open(directory,
                StandardOpenOption.READ)) {
            channel.force(true);
        }
    }
}
