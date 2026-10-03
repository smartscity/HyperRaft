package io.hyperraft.storage.log;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.CRC32;

/** Simple atomic file rewrite; durable ACKs follow a forced file and directory. */
public final class FileLogStorage implements LogStorage {
    private static final int MAGIC = 0x48524c47;
    private static final int VERSION = 2;
    private static final int MAX_FILE_BYTES = 64 * 1024 * 1024;
    private static final int MAX_ENTRY_BYTES = 32 * 1024;
    private final Path directory;
    private final Path file;
    private volatile State state;

    public FileLogStorage(Path root, NodeId nodeId, GroupId groupId) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(groupId, "groupId");
        directory = root.toAbsolutePath().normalize().resolve(encode(nodeId.value()))
                .resolve(encode(groupId.value()));
        file = directory.resolve("log.data");
        state = load();
    }

    @Override
    public synchronized void append(LogEntry entry) {
        append(List.of(entry));
    }

    @Override
    public synchronized void append(List<LogEntry> entries) {
        if (entries.isEmpty()) {
            return;
        }
        State before = state;
        ArrayList<LogEntry> updated = new ArrayList<>(before.entries());
        addContiguous(updated, entries);
        persist(new State(List.copyOf(updated), before.commitIndex()));
    }

    @Override
    public Optional<LogEntry> entry(long index) {
        State snapshot = state;
        return index >= 1 && index <= snapshot.entries().size()
                ? Optional.of(snapshot.entries().get(Math.toIntExact(index - 1)))
                : Optional.empty();
    }

    @Override
    public List<LogEntry> entries(long fromInclusive, long toInclusive) {
        State snapshot = state;
        if (fromInclusive < 1 || toInclusive < fromInclusive - 1
                || toInclusive > snapshot.entries().size()) {
            throw new IllegalArgumentException("invalid log range");
        }
        if (toInclusive < fromInclusive) {
            return List.of();
        }
        return snapshot.entries().subList(Math.toIntExact(fromInclusive - 1),
                Math.toIntExact(toInclusive));
    }

    @Override
    public long lastIndex() {
        return state.entries().size();
    }

    @Override
    public long lastTerm() {
        List<LogEntry> entries = state.entries();
        return entries.isEmpty() ? 0 : entries.getLast().term();
    }

    @Override
    public long commitIndex() {
        return state.commitIndex();
    }

    @Override
    public synchronized void truncateSuffix(long lastIndexKept) {
        State before = state;
        if (lastIndexKept < before.commitIndex()
                || lastIndexKept > before.entries().size()) {
            throw new IllegalArgumentException("cannot truncate committed or absent entries");
        }
        if (lastIndexKept != before.entries().size()) {
            persist(new State(List.copyOf(before.entries().subList(0,
                    Math.toIntExact(lastIndexKept))), before.commitIndex()));
        }
    }

    @Override
    public synchronized void commit(long index) {
        State before = state;
        if (index < before.commitIndex() || index > before.entries().size()) {
            throw new IllegalArgumentException("invalid commit index");
        }
        if (index != before.commitIndex()) {
            persist(new State(before.entries(), index));
        }
    }

    @Override
    public synchronized void replaceSuffix(long lastIndexKept,
                                           List<LogEntry> replacement,
                                           long newCommitIndex) {
        State before = state;
        if (lastIndexKept < before.commitIndex()
                || lastIndexKept > before.entries().size()
                || newCommitIndex < before.commitIndex()) {
            throw new IllegalArgumentException("unsafe suffix replacement");
        }
        ArrayList<LogEntry> updated = new ArrayList<>(before.entries().subList(0,
                Math.toIntExact(lastIndexKept)));
        addContiguous(updated, replacement);
        if (newCommitIndex > updated.size()) {
            throw new IllegalArgumentException("commit exceeds log");
        }
        State after = new State(List.copyOf(updated), newCommitIndex);
        if (!after.equals(before)) {
            persist(after);
        }
    }

    private static void addContiguous(List<LogEntry> target, List<LogEntry> added) {
        for (LogEntry entry : added) {
            Objects.requireNonNull(entry, "entry");
            if (entry.index() != target.size() + 1 || entry.payload().length > MAX_ENTRY_BYTES) {
                throw new IllegalArgumentException("noncontiguous or oversized LogEntry");
            }
            target.add(entry);
        }
    }

    private State load() {
        if (!Files.exists(file)) {
            return new State(List.of(), 0);
        }
        try {
            byte[] raw = Files.readAllBytes(file);
            if (raw.length < 24 || raw.length > MAX_FILE_BYTES) {
                throw new IllegalStateException("invalid log file size");
            }
            CRC32 checksum = new CRC32();
            checksum.update(raw, 0, raw.length - 4);
            ByteBuffer bytes = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
            if (bytes.getInt() != MAGIC) {
                throw new IllegalStateException("invalid log file header");
            }
            int version = bytes.getInt();
            if (version != 1 && version != VERSION) {
                throw new IllegalStateException("invalid log file version");
            }
            long committed = bytes.getLong();
            int count = bytes.getInt();
            if (count < 0 || count > (raw.length - 24) / (version == 1 ? 20 : 21)) {
                throw new IllegalStateException("invalid log entry count");
            }
            ArrayList<LogEntry> entries = new ArrayList<>(count);
            for (int index = 1; index <= count; index++) {
                if (bytes.remaining() < (version == 1 ? 24 : 25)) {
                    throw new IllegalStateException("truncated log entry");
                }
                long storedIndex = bytes.getLong();
                long term = bytes.getLong();
                LogEntryKind kind = version == 1 ? LogEntryKind.DATA
                        : kind(bytes.get());
                int length = bytes.getInt();
                if (storedIndex != index || length < 0 || length > MAX_ENTRY_BYTES
                        || length > bytes.remaining() - 4) {
                    throw new IllegalStateException("invalid log entry");
                }
                byte[] payload = new byte[length];
                bytes.get(payload);
                entries.add(new LogEntry(storedIndex, term, kind, payload));
            }
            if (bytes.remaining() != 4 || Integer.toUnsignedLong(bytes.getInt())
                    != checksum.getValue() || committed < 0 || committed > entries.size()) {
                throw new IllegalStateException("log checksum or commit index invalid");
            }
            return new State(List.copyOf(entries), committed);
        } catch (IOException exception) {
            throw new IllegalStateException("unable to load log", exception);
        }
    }

    private void persist(State after) {
        int size = 24;
        for (LogEntry entry : after.entries()) {
            size = Math.addExact(size, 21 + entry.payload().length);
        }
        if (size > MAX_FILE_BYTES) {
            throw new IllegalStateException("log file size limit exceeded");
        }
        ByteBuffer bytes = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN);
        bytes.putInt(MAGIC).putInt(VERSION).putLong(after.commitIndex());
        bytes.putInt(after.entries().size());
        for (LogEntry entry : after.entries()) {
            byte[] payload = entry.payload();
            bytes.putLong(entry.index()).putLong(entry.term())
                    .put((byte) (entry.kind() == LogEntryKind.DATA ? 1 : 2));
            bytes.putInt(payload.length).put(payload);
        }
        CRC32 checksum = new CRC32();
        checksum.update(bytes.array(), 0, bytes.position());
        bytes.putInt((int) checksum.getValue()).flip();
        try {
            Files.createDirectories(directory);
            Path temporary = directory.resolve("log.data.tmp");
            try (FileChannel channel = FileChannel.open(temporary,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE)) {
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
                channel.force(true);
            }
            state = after;
        } catch (IOException exception) {
            throw new IllegalStateException("unable to persist log", exception);
        }
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static LogEntryKind kind(byte code) {
        return switch (code) {
            case 1 -> LogEntryKind.DATA;
            case 2 -> LogEntryKind.NO_OP;
            default -> throw new IllegalStateException("invalid log entry kind");
        };
    }

    private record State(List<LogEntry> entries, long commitIndex) {
    }
}
