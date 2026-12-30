package io.hyperraft.storage.log;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * How the serialized owner acquires a rollover file. Only an already
 * published extension can omit a header and the directory force.
 */
enum SegmentTarget {
    CREATE {
        @Override
        FileChannel open(Path path) throws IOException {
            Files.createDirectories(path.getParent());
            return FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
    },
    RESERVED {
        @Override
        FileChannel open(Path path) throws IOException {
            return FileChannel.open(path, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        }
    },
    EXTEND {
        @Override
        FileChannel open(Path path) throws IOException {
            return FileChannel.open(path, StandardOpenOption.WRITE);
        }
    };

    abstract FileChannel open(Path path) throws IOException;
}
