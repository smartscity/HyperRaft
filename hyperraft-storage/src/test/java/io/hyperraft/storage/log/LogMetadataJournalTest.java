package io.hyperraft.storage.log;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.EnumMap;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Specifies journal migration, publication, recovery and bounded checkpoint rules.
 *
 * <p>Authored for the 2026-11-11 redesign; execution is explicitly deferred.
 */
class LogMetadataJournalTest {
    private static final NodeId NODE = new NodeId("journal-node");
    private static final GroupId GROUP = new GroupId("journal-group");

    @Test
    void migratesLegacyMetadataAndRejectsTheOldReader(@TempDir Path root) throws Exception {
        Path directory = directory(root);
        var segment = LogSegment.create(directory.resolve("segments/00000000000000000001.log"),
                1, new LogRecordCodec());
        segment.append(List.of(entry(1), entry(2)), new LogRecordCodec());
        var guard = new AtomicStorageFile(directory.resolve("log.meta"));
        new DurableLogMetadata(0, 0, 2, 1).save(guard);
        try (var upgraded = open(root)) {
            assertEquals(2, upgraded.lastIndex());
            assertEquals(1, upgraded.commitIndex());
            upgraded.commit(2);
        }
        assertThrows(IllegalStateException.class, () -> DurableLogMetadata.load(guard));
        assertEquals(LogMetadataJournalCodec.GUARD_BYTES, Files.size(directory.resolve("log.meta")));
        try (var recovered = open(root)) {
            assertEquals(2, recovered.commitIndex());
            assertEquals(entry(2), recovered.entry(2).orElseThrow());
        }
    }

    @Test
    void ordinaryAppendAndCommitDoNotReplaceTheGuardOrForceDirectory(@TempDir Path root)
            throws Exception {
        var counts = new EnumMap<LogIoObserver.ForceTarget, Integer>(LogIoObserver.ForceTarget.class);
        var observer = new LogIoObserver() {
            @Override
            public void forced(ForceTarget target, long duration) {
                counts.merge(target, 1, Integer::sum);
            }
        };
        try (var log = new FileLogStorage(root, NODE, GROUP, 65536, observer)) {
            log.append(entry(1));
            log.commit(1);
            byte[] guard = Files.readAllBytes(directory(root).resolve("log.meta"));
            counts.clear();
            log.append(List.of(entry(2), entry(3)));
            assertEquals(1, log.commitIndex());
            log.commit(3);
            assertEquals(1, counts.get(LogIoObserver.ForceTarget.DATA));
            assertEquals(2, counts.get(LogIoObserver.ForceTarget.METADATA));
            assertEquals(0, counts.getOrDefault(LogIoObserver.ForceTarget.DIRECTORY, 0));
            assertArrayEquals(guard, Files.readAllBytes(directory(root).resolve("log.meta")));
        }
    }

    @Test
    void incompleteTrailingRecordRecoversThePreviousDurableBoundary(@TempDir Path root)
            throws Exception {
        initialize(root);
        Path journal = journal(root);
        long length = Files.size(journal);
        Files.write(journal, new byte[] {1, 2, 3}, StandardOpenOption.APPEND);
        try (var recovered = open(root)) {
            assertEquals(1, recovered.lastIndex());
            assertEquals(1, recovered.commitIndex());
            assertEquals(length, Files.size(journal));
        }
    }

    @Test
    void completeCorruptFinalRecordFailsBeforeDataRecovery(@TempDir Path root) throws Exception {
        initialize(root);
        Path segment = directory(root).resolve("segments/00000000000000000001.log");
        byte[] original = Files.readAllBytes(segment);
        Files.write(journal(root), new byte[LogMetadataJournalCodec.RECORD_BYTES], StandardOpenOption.APPEND);
        assertThrows(IllegalStateException.class, () -> open(root));
        assertArrayEquals(original, Files.readAllBytes(segment));
    }

    @Test
    void missingOrForeignJournalNeverFallsBackToGuardMetadata(@TempDir Path root) throws Exception {
        Path first = root.resolve("first");
        Path second = root.resolve("second");
        initialize(first);
        initialize(second);
        byte[] foreign = Files.readAllBytes(journal(second));
        Files.delete(journal(first));
        assertThrows(StorageIoFailure.class, () -> open(first));
        Files.write(journal(first), foreign);
        assertThrows(IllegalStateException.class, () -> open(first));
    }

    @Test
    void sequenceGapAndCommittedRegressionFailClosed(@TempDir Path root) throws Exception {
        var codec = new LogMetadataJournalCodec();
        for (boolean regress : List.of(false, true)) {
            Path trial = root.resolve(Boolean.toString(regress));
            initialize(trial);
            byte[] record = codec.encodeUpdate(regress ? 3 : 4,
                    new DurableLogMetadata(0, 0, 1, regress ? 0 : 1));
            Files.write(journal(trial), record, StandardOpenOption.APPEND);
            assertThrows(IllegalStateException.class, () -> open(trial));
        }
    }

    @Test
    void boundedCheckpointPreservesLastAndCommitBeforeTheNextAppend(@TempDir Path root)
            throws Exception {
        initialize(root);
        fillJournal(root);
        try (var log = open(root)) {
            log.append(entry(2));
            assertEquals(1, log.commitIndex());
            assertEquals(LogMetadataJournalCodec.HEADER_BYTES + LogMetadataJournalCodec.RECORD_BYTES,
                    Files.size(journal(root)));
        }
        try (var recovered = open(root)) {
            assertEquals(2, recovered.lastIndex());
            assertEquals(1, recovered.commitIndex());
            recovered.commit(2);
        }
        try (var recovered = open(root)) {
            assertEquals(2, recovered.commitIndex());
        }
    }

    @Test
    void failedCheckpointPreservesPreviousPublicationAndPoisonsTheWriter(@TempDir Path root)
            throws Exception {
        initialize(root);
        fillJournal(root);
        Path temporary = directory(root).resolve(LogMetadataJournal.FILE_NAME + ".tmp");
        Files.createDirectory(temporary);
        try (var log = open(root)) {
            assertThrows(StorageIoFailure.class, () -> log.append(entry(2)));
            assertEquals(1, log.lastIndex());
            assertThrows(IllegalStateException.class, () -> log.commit(1));
        }
        Files.delete(temporary);
        try (var recovered = open(root)) {
            assertEquals(1, recovered.lastIndex());
            assertEquals(1, recovered.commitIndex());
            recovered.append(entry(2));
            recovered.commit(2);
        }
    }

    @Test
    void reusesActiveChannelsAndReleasesThemBeforeDestructiveMutationAndClose(@TempDir Path root) {
        initialize(root);
        var dataChannels = new ArrayList<FileChannel>();
        var metadataChannels = new ArrayList<FileChannel>();
        var io = new DurableFileIo() {
            @Override
            public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                DurableFileIo.SYSTEM.write(channel, bytes);
            }

            @Override
            public void force(FileChannel channel, boolean metadata) throws IOException {
                (metadata ? metadataChannels : dataChannels).add(channel);
                DurableFileIo.SYSTEM.force(channel, metadata);
            }
        };
        try (var log = new FileLogStorage(root, NODE, GROUP, 65536, LogIoObserver.DISABLED, io)) {
            log.append(entry(2));
            log.append(entry(3));
            assertSame(dataChannels.get(0), dataChannels.get(1));
            assertSame(metadataChannels.get(0), metadataChannels.get(1));
            log.truncateSuffix(2);
            assertFalse(dataChannels.get(0).isOpen());
            log.append(entry(3));
            assertNotSame(dataChannels.get(0), dataChannels.get(2));
        }
        assertTrue(dataChannels.stream().noneMatch(FileChannel::isOpen));
        assertTrue(metadataChannels.stream().noneMatch(FileChannel::isOpen));
    }

    @Test
    void partialJournalWritePoisonsOwnerAndDoesNotPublishAppendedData(@TempDir Path root) {
        initialize(root);
        var io = new DurableFileIo() {
            @Override
            public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                if (bytes.remaining() == LogMetadataJournalCodec.RECORD_BYTES) {
                    ByteBuffer half = bytes.slice();
                    half.limit(half.remaining() / 2);
                    DurableFileIo.SYSTEM.write(channel, half);
                    throw new IOException("partial metadata update");
                }
                DurableFileIo.SYSTEM.write(channel, bytes);
            }

            @Override
            public void force(FileChannel channel, boolean metadata) throws IOException {
                DurableFileIo.SYSTEM.force(channel, metadata);
            }
        };
        try (var log = new FileLogStorage(root, NODE, GROUP, 65536, LogIoObserver.DISABLED, io)) {
            assertThrows(StorageIoFailure.class, () -> log.append(entry(2)));
            assertThrows(IllegalStateException.class, () -> log.entry(1));
            assertEquals(1, log.lastIndex());
        }
        try (var recovered = open(root)) {
            assertEquals(1, recovered.lastIndex());
            assertEquals(1, recovered.commitIndex());
            recovered.append(entry(2));
        }
    }

    @Test
    void failedJournalForceHasAnUncertainOutcomeButCannotAdvanceLiveVisibility(@TempDir Path root) {
        initialize(root);
        var io = new DurableFileIo() {
            @Override
            public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
                DurableFileIo.SYSTEM.write(channel, bytes);
            }

            @Override
            public void force(FileChannel channel, boolean metadata) throws IOException {
                if (metadata) {
                    throw new IOException("metadata force failed");
                }
                DurableFileIo.SYSTEM.force(channel, false);
            }
        };
        try (var log = new FileLogStorage(root, NODE, GROUP, 65536, LogIoObserver.DISABLED, io)) {
            assertThrows(StorageIoFailure.class, () -> log.append(entry(2)));
            assertEquals(1, log.lastIndex());
            assertEquals(1, log.commitIndex());
        }
        try (var recovered = open(root)) {
            assertTrue(recovered.lastIndex() == 1 || recovered.lastIndex() == 2);
            assertEquals(1, recovered.commitIndex());
            assertEquals(entry(1), recovered.entry(1).orElseThrow());
        }
    }

    @Test
    void closeIsIdempotentAndRetainsOnlyPublishedMetadata(@TempDir Path root) {
        var log = open(root);
        log.append(entry(1));
        log.close();
        log.close();
        assertThrows(IllegalStateException.class, () -> log.append(entry(2)));
        assertEquals(1, log.lastIndex(), "stopped diagnostics retain the published metadata");
        assertEquals(0, log.commitIndex());
        assertThrows(IllegalStateException.class, () -> log.entry(1));
        try (var recovered = open(root)) {
            assertEquals(1, recovered.lastIndex());
        }
    }

    private static void initialize(Path root) {
        try (var log = open(root)) {
            log.append(entry(1));
            log.commit(1);
        }
    }

    private static void fillJournal(Path root) throws IOException {
        var codec = new LogMetadataJournalCodec();
        var guard = codec.decodeGuard(Files.readAllBytes(directory(root).resolve("log.meta")));
        var metadata = new DurableLogMetadata(0, 0, 1, 1);
        ByteBuffer full = ByteBuffer.allocate(LogMetadataJournal.MAX_BYTES);
        full.put(codec.encodeCheckpoint(guard.identity(), 0, metadata));
        for (int index = 1; index <= LogMetadataJournal.MAX_RECORDS; index++) {
            full.put(codec.encodeUpdate(index, metadata));
        }
        new AtomicStorageFile(journal(root)).replace(full.array());
    }

    private static FileLogStorage open(Path root) {
        return new FileLogStorage(root, NODE, GROUP);
    }

    private static Path directory(Path root) {
        return ReplicaStorageDirectory.at(root, NODE, GROUP).path();
    }

    private static Path journal(Path root) {
        return directory(root).resolve(LogMetadataJournal.FILE_NAME);
    }

    private static LogEntry entry(long index) {
        return new LogEntry(index, 1, new byte[] {(byte) index});
    }
}
