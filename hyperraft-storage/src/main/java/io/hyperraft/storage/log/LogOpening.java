package io.hyperraft.storage.log;

import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.DurableFileIo;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.file.StorageIoFailure;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Selects an on-disk layout at replica assembly. Only an empty new log can
 * opt into journal creation. Established segmented and legacy logs keep their
 * original recovery rules. No worker consults the configuration again.
 */
record LogOpening(LogLayout layout, DurableLogMetadata bounds) {
    static final String JOURNAL_OPTION = "hyperraft.experimental.journalV2";
    private static final byte[] GUARD = {'H', 'R', 'J', '2'};

    static LogOpening open(ReplicaStorageDirectory directory, int segmentBytes,
                           LogIoObserver observer, DurableFileIo io) {
        var metadata = file(directory, "log.meta", observer, io);
        var legacy = directory.file("log.data");
        var guard = file(directory, "segments/.journal-v2", observer, io);
        var segments = new SegmentCatalog(directory.path().resolve("segments"), segmentBytes,
                new LogRecordCodec(), observer, io);
        boolean enabled = Boolean.getBoolean(JOURNAL_OPTION);
        if (guard.exists()) {
            if (!metadata.exists() || legacy.exists() || !Arrays.equals(guard.read(GUARD.length), GUARD)
                    || !PublicationJournal.isJournal(directory.path().resolve("log.meta"))) {
                throw LogRecordCodec.corrupt("invalid journal guard or missing journal");
            }
            if (!enabled) {
                throw new IllegalStateException("journal v2 requires explicit opt-in");
            }
            forceParents(directory, observer, io);
            return journal(segments, PublicationJournal.open(directory.path().resolve("log.meta"),
                    metadata, observer, io));
        }
        if (metadata.exists()) {
            var recovered = DurableLogMetadata.load(metadata);
            segments.recover(recovered);
            return new LogOpening(new LogLayout.Segmented(segments, metadata), recovered);
        }
        if (legacy.exists()) {
            return migrate(legacy, segments, metadata);
        }
        if (segments.hasFiles()) {
            throw LogRecordCodec.corrupt("segment files without durable metadata");
        }
        var empty = DurableLogMetadata.empty();
        if (enabled) {
            requireEmpty(directory);
            guard.replace(GUARD);
            forceParents(directory, observer, io);
            return journal(segments, PublicationJournal.create(directory.path().resolve("log.meta"),
                    metadata, observer, io, empty));
        }
        empty.save(metadata);
        return new LogOpening(new LogLayout.Segmented(segments, metadata), empty);
    }

    /**
     * Anchors the replica and node names below the configured durable root.
     * Repeat on reopen in case the previous process exited during creation.
     */
    private static void forceParents(ReplicaStorageDirectory directory,
                                     LogIoObserver observer, DurableFileIo io) {
        var node = directory.path().getParent();
        try {
            LogSegment.forceDirectory(node, observer, io);
            LogSegment.forceDirectory(node.getParent(), observer, io);
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to persist replica directory hierarchy", failure);
        }
    }

    /**
     * Rejects a missing log in an existing replica even if no segment survives.
     * Only a new, empty replica directory qualifies for v2 creation.
     */
    private static void requireEmpty(ReplicaStorageDirectory directory) {
        if (Files.notExists(directory.path())) {
            return;
        }
        try (var files = Files.newDirectoryStream(directory.path())) {
            if (files.iterator().hasNext()) {
                throw LogRecordCodec.corrupt("cannot initialize journal in nonempty replica directory");
            }
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to inspect replica directory", failure);
        }
    }

    private static LogOpening journal(SegmentCatalog segments, PublicationJournal journal) {
        return new LogOpening(new JournalLayout(segments, journal), journal.latest());
    }

    private static AtomicStorageFile file(ReplicaStorageDirectory directory, String name,
                                          LogIoObserver observer, DurableFileIo io) {
        return observer == LogIoObserver.DISABLED && io == DurableFileIo.SYSTEM
                ? directory.file(name)
                : new AtomicStorageFile(directory.path().resolve(name),
                        nanos -> observer.forced(LogIoObserver.ForceTarget.METADATA, nanos),
                        observer::wrote,
                        nanos -> observer.forced(LogIoObserver.ForceTarget.DIRECTORY, nanos), io);
    }

    private static LogOpening migrate(AtomicStorageFile legacy, SegmentCatalog segments,
                                      AtomicStorageFile metadata) {
        var old = new LogFileCodec().decode(legacy.read(LogFileCodec.MAX_FILE_BYTES));
        segments.resetForMigration();
        if (!old.entries().isEmpty()) {
            segments.append(old.entries());
        }
        var migrated = new DurableLogMetadata(old.boundaryIndex(), old.boundaryTerm(),
                old.lastIndex(), old.commitIndex());
        migrated.save(metadata);
        return new LogOpening(new LogLayout.Segmented(segments, metadata), migrated);
    }
}
