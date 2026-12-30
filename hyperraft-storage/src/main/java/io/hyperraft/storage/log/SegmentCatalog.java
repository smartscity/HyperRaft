package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.storage.file.DurableFileIo;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.NavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.stream.Stream;

/**
 * Owns deterministic segment discovery, indexed lookup, rotation, and cleanup.
 */
final class SegmentCatalog {
    private static final String SUFFIX = ".log";
    private final DurableFileIo io;
    private final Path directory;
    private final int maxSegmentBytes;
    private final LogRecordCodec codec;
    private final LogIoObserver observer;
    private final NavigableMap<Long, LogSegment> segments = new ConcurrentSkipListMap<>();

    private LogSegment reserved;

    /**
     * Allocate the first empty name off the rollover path. No descriptor
     * or buffered data survives this call. The name starts above the
     * authoritative checkpoint, so existing orphan recovery discards it.
     */
    void reserveFirst(CheckpointImage image, long first) {
        if (reserved != null || image == null || !image.canReserve(maxSegmentBytes - LogRecordCodec.HEADER_BYTES)
                || !segments.isEmpty()) {
            return;
        }
        Path file = path(first);
        try {
            Files.createDirectories(directory);
            Files.createFile(file);
            reserved = new LogSegment(file, first, observer, io);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to reserve first segment " + file, failure);
        }
    }

    int segmentCount() {
        return segments.size();
    }

    long activeSegmentBytes() {
        return segments.isEmpty() ? 0 : segments.lastEntry().getValue().logicalEnd();
    }

    SegmentCatalog(Path directory, int maxSegmentBytes, LogRecordCodec codec,
                   LogIoObserver observer) {
        this(directory, maxSegmentBytes, codec, observer, DurableFileIo.SYSTEM);
    }

    SegmentCatalog(Path directory, int maxSegmentBytes, LogRecordCodec codec,
                   LogIoObserver observer, DurableFileIo io) {
        this.io = io;
        this.directory = directory;
        this.maxSegmentBytes = maxSegmentBytes;
        this.codec = codec;
        this.observer = observer;
    }

    boolean hasFiles() {
        try {
            if (!Files.exists(directory)) {
                return false;
            }
            try (Stream<Path> files = Files.list(directory)) {
                return files.findAny().isPresent();
            }
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to inspect log segment directory", failure);
        }
    }

    void recover(DurableLogMetadata metadata) {
        try {
            if (!Files.exists(directory)) {
                if (metadata.lastIndex() > metadata.boundaryIndex()) {
                    throw LogRecordCodec.corrupt("missing segment directory");
                }
                return;
            }
            boolean orphanDeleted = false;
            try (Stream<Path> files = Files.list(directory)) {
                List<Path> discovered = files.filter(path -> path.getFileName().toString()
                        .endsWith(SUFFIX)).sorted().toList();
                for (int position = 0; position < discovered.size(); position++) {
                    Path path = discovered.get(position);
                    long base = parseBase(path);
                    if (base > metadata.lastIndex()) {
                        Files.delete(path);
                        orphanDeleted = true;
                        continue;
                    }
                    long nextBase = position + 1 < discovered.size()
                            ? parseBase(discovered.get(position + 1)) : Long.MAX_VALUE;
                    if (metadata.lastIndex() == metadata.boundaryIndex()
                            || nextBase <= metadata.boundaryIndex() + 1) {
                        Files.delete(path);
                        orphanDeleted = true;
                        continue;
                    }
                    LogSegment segment = scan(path, base, metadata.lastIndex());
                    if (segments.putIfAbsent(base, segment) != null) {
                        throw LogRecordCodec.corrupt("duplicate segment");
                    }
                }
            }
            if (orphanDeleted) {
                LogSegment.forceDirectory(directory, observer, io);
            }
            if (metadata.lastIndex() > metadata.boundaryIndex()) {
                if (segments.isEmpty() || segments.firstEntry().getKey() > metadata.boundaryIndex() + 1) {
                    throw LogRecordCodec.corrupt("missing retained prefix");
                }
                long expected = segments.firstEntry().getKey();
                long previousTerm = 0;
                boolean checkedBoundary = false;
                for (LogSegment segment : segments.values()) {
                    if (segment.baseIndex() != expected || segment.count() == 0) {
                        throw LogRecordCodec.corrupt("segment gap or overlap");
                    }
                    for (long index = segment.baseIndex(); index <= segment.lastIndex(); index++) {
                        long term = segment.term(index);
                        if (term < previousTerm) {
                            throw LogRecordCodec.corrupt("decreasing term");
                        }
                        if (index == metadata.boundaryIndex()) {
                            checkedBoundary = true;
                            if (term != metadata.boundaryTerm()) {
                                throw LogRecordCodec.corrupt("snapshot boundary term");
                            }
                        }
                        previousTerm = term;
                    }
                    expected = segment.lastIndex() + 1;
                }
                if (expected != metadata.lastIndex() + 1
                        || (!checkedBoundary && previousTerm > 0
                                && segmentAt(metadata.boundaryIndex() + 1).term(
                                        metadata.boundaryIndex() + 1) < metadata.boundaryTerm())) {
                    throw LogRecordCodec.corrupt("missing log suffix or term regression");
                }
            } else if (!segments.isEmpty()) {
                throw LogRecordCodec.corrupt("segments beyond empty boundary");
            }
            compactPrefix(metadata.boundaryIndex());
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to recover log segments " + directory, failure);
        }
    }

    private LogSegment scan(Path path, long base, long lastIndex) throws IOException {
        LogSegment segment = new LogSegment(path, base, observer, io);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ,
                StandardOpenOption.WRITE)) {
            ByteBuffer header = ByteBuffer.allocate(LogRecordCodec.HEADER_BYTES);
            LogSegment.readFully(channel, header, 0);
            codec.validateHeader(header.flip(), base);
            long length = channel.size();
            long position = LogRecordCodec.HEADER_BYTES;
            while (base + segment.count() <= lastIndex) {
                if (position == length) {
                    break;
                }
                if (position + LogRecordCodec.RECORD_HEADER_BYTES > length) {
                    throw LogRecordCodec.corrupt("missing durable record");
                }
                ByteBuffer recordHeader = ByteBuffer.allocate(LogRecordCodec.RECORD_HEADER_BYTES);
                LogSegment.readFully(channel, recordHeader, position);
                LogRecordCodec.RecordHeader parsed = codec.parseHeader(recordHeader.flip());
                if (parsed.index() != base + segment.count()
                        || position + parsed.totalBytes() > length) {
                    throw LogRecordCodec.corrupt("record discontinuity or truncated payload");
                }
                ByteBuffer record = ByteBuffer.allocate(parsed.totalBytes());
                LogSegment.readFully(channel, record, position);
                codec.validate(record.flip(), parsed);
                segment.index(parsed.index(), parsed.term(), Math.toIntExact(position),
                        parsed.totalBytes());
                position += parsed.totalBytes();
            }
            if (position < length) {
                channel.truncate(position);
                LogSegment.force(channel, true, observer, io);
                observer.truncated(length - position);
            }
        }
        return segment;
    }

    void append(List<LogEntry> entries) {
        append(entries, 32);
    }

    /**
     * Uses a prepared image only when the entire generation fits the active
     * segment. Recovered tails and split generations retain normal packing.
     */
    void checkpoint(List<LogEntry> entries, CheckpointImage image) {
        if (reserved != null) {
            var batch = RolloverBatch.plan(image, entries, List.of(),
                    maxSegmentBytes - LogRecordCodec.HEADER_BYTES, codec);
            if (batch == null) {
                throw LogRecordCodec.corrupt("missing reserved checkpoint image");
            }
            publishFirst(batch);
            return;
        }
        if (image != null && !entries.isEmpty()) {
            LogSegment active = segments.isEmpty() ? null : segments.lastEntry().getValue();
            int end = active == null ? LogRecordCodec.HEADER_BYTES : active.logicalEnd();
            int bytes = image.bytesFor(entries);
            if (bytes <= maxSegmentBytes - end) {
                if (active == null) {
                    long first = entries.getFirst().index();
                    active = LogSegment.create(path(first), first, codec, observer, io);
                    segments.put(first, active);
                }
                active.appendPrepared(entries, codec, image, bytes);
                return;
            }
        }
        append(entries, entries.size());
    }

    /**
     * Materializes an overflowing generation and its triggering publication
     * under one storage owner. A split or recovered suffix still uses checked
     * segment packing. Neither path changes the authoritative metadata.
     */
    void rollover(List<LogEntry> prefix, CheckpointImage image, List<LogEntry> incoming) {
        LogSegment active = segments.isEmpty() ? null : segments.lastEntry().getValue();
        int end = active == null ? LogRecordCodec.HEADER_BYTES : active.logicalEnd();
        var batch = RolloverBatch.plan(image, prefix, incoming, maxSegmentBytes - end, codec);
        if (batch == null) {
            checkpoint(prefix, image);
            append(incoming);
            return;
        }
        if (active == null) {
            publishFirst(batch);
        } else {
            active.rollover(batch, codec, SegmentTarget.EXTEND);
        }
    }

    /**
     * A reservation never authorizes an append. Rollover checks the base,
     * writes the header from scratch and forces both the file and parent
     * before the read catalog receives this segment.
     */
    private void publishFirst(RolloverBatch batch) {
        long first = batch.prefix().getFirst().index();
        LogSegment segment = reserved == null ? new LogSegment(path(first), first, observer, io) : reserved;
        segment.rollover(batch, codec, reserved == null ? SegmentTarget.CREATE : SegmentTarget.RESERVED);
        segments.put(first, segment);
        reserved = null;
    }

    private void append(List<LogEntry> entries, int limit) {
        int cursor = 0;
        while (cursor < entries.size()) {
            LogSegment active = segments.isEmpty() ? null : segments.lastEntry().getValue();
            if (active == null || (active.count() > 0
                    && active.logicalEnd() + LogRecordCodec.RECORD_OVERHEAD
                            + entries.get(cursor).payloadLength() > maxSegmentBytes)) {
                boolean rotated = active != null;
                active = LogSegment.create(path(entries.get(cursor).index()),
                        entries.get(cursor).index(), codec, observer, io);
                segments.put(active.baseIndex(), active);
                if (rotated) {
                    observer.rotated();
                }
            }
            int start = cursor;
            int bytes = active.logicalEnd();
            while (cursor < entries.size() && cursor - start < limit) {
                LogEntry entry = entries.get(cursor);
                int length = LogRecordCodec.RECORD_OVERHEAD + entry.payloadLength();
                if (bytes + length > maxSegmentBytes) {
                    break;
                }
                bytes += length;
                cursor++;
            }
            if (cursor == start) {
                throw new IllegalArgumentException("record exceeds empty segment capacity");
            }
            active.append(entries.subList(start, cursor), codec);
        }
    }

    LogEntry entry(long index) {
        return segmentAt(index).read(index, codec);
    }

    List<LogEntry> entries(long from, long to) {
        ArrayList<LogEntry> result = new ArrayList<>();
        for (long index = from; index <= to;) {
            LogSegment segment = segmentAt(index);
            long through = Math.min(to, segment.lastIndex());
            result.addAll(segment.readRange(index, through, codec));
            index = through + 1;
        }
        return List.copyOf(result);
    }

    long term(long index) {
        return segmentAt(index).term(index);
    }

    void truncateSuffix(long lastIndex) {
        List<LogSegment> removed = new ArrayList<>(segments.tailMap(lastIndex + 1, true).values());
        for (LogSegment segment : removed) {
            segments.remove(segment.baseIndex());
            segment.delete();
        }
        forceAfterDelete(removed);
        if (!segments.isEmpty()) {
            LogSegment active = segments.lastEntry().getValue();
            if (active.lastIndex() > lastIndex) {
                active.truncateAfter(lastIndex);
            }
        }
    }

    void compactPrefix(long boundaryIndex) {
        List<LogSegment> removed = new ArrayList<>();
        for (LogSegment segment : segments.values()) {
            if (segment.lastIndex() <= boundaryIndex) {
                removed.add(segment);
            }
        }
        for (LogSegment segment : removed) {
            segments.remove(segment.baseIndex());
            segment.delete();
        }
        forceAfterDelete(removed);
    }

    private void forceAfterDelete(List<LogSegment> removed) {
        if (removed.isEmpty()) {
            return;
        }
        try {
            LogSegment.forceDirectory(directory, observer, io);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to force log segment directory", failure);
        }
    }

    private LogSegment segmentAt(long index) {
        var candidate = segments.floorEntry(index);
        if (candidate == null || candidate.getValue().lastIndex() < index) {
            throw LogRecordCodec.corrupt("missing indexed entry " + index);
        }
        return candidate.getValue();
    }

    private Path path(long base) {
        String digits = Long.toString(base);
        return directory.resolve("0".repeat(20 - digits.length()) + digits + SUFFIX);
    }

    private long parseBase(Path path) {
        String name = path.getFileName().toString();
        if (!name.matches("[0-9]{20}\\.log")) {
            throw LogRecordCodec.corrupt("invalid segment filename");
        }
        try {
            long base = Long.parseLong(name.substring(0, 20));
            if (base < 1) {
                throw new NumberFormatException("nonpositive base");
            }
            return base;
        } catch (NumberFormatException failure) {
            throw LogRecordCodec.corrupt("invalid segment base");
        }
    }

    void resetForMigration() {
        try {
            if (Files.exists(directory)) {
                try (Stream<Path> files = Files.list(directory)) {
                    for (Path path : files.filter(file -> file.getFileName().toString()
                            .endsWith(SUFFIX)).toList()) {
                        Files.delete(path);
                    }
                }
                LogSegment.forceDirectory(directory, observer, io);
            }
            segments.clear();
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to reset incomplete log migration", failure);
        }
    }
}
