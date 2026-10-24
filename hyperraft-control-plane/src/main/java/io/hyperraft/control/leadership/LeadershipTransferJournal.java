package io.hyperraft.control.leadership;

import io.hyperraft.control.file.AtomicControlFile;
import io.hyperraft.control.node.ControlMetadataFailure;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Owns forced transfer intent publication and conservative restart recovery.
 *
 * <p>The Control composition root must hold the existing metadata-directory
 * exclusive lock throughout this object's lifetime. Publication runs on bounded
 * Control workers, never the Raft dispatcher. An ambiguous I/O error poisons all
 * subsequent admission; it cannot be repaired by replacing the file with empty state.
 */
public final class LeadershipTransferJournal {
    public static final int MAX_RECORDS = 1024;
    private static final int MAX_ARCHIVED = 1024;
    private final AtomicControlFile file;
    private final ClusterId cluster;
    private final UUID storeId;
    private Image image;
    private boolean poisoned;

    /**
     * Opens the exact deployment-bound store, initializing only when explicitly requested.
     *
     * <p>An interrupted first initialization can resume only from a matching
     * empty revision-zero image. Missing metadata after use is always an error.
     */
    public LeadershipTransferJournal(Path directory, ClusterId cluster, UUID expectedStoreId,
                                     boolean initialize) {
        this.cluster = Objects.requireNonNull(cluster);
        this.storeId = Objects.requireNonNull(expectedStoreId);
        this.file = new AtomicControlFile(directory, "leadership-transfers.bin");
        var manifest = new AtomicControlFile(directory, "leadership-transfer-store.bin");
        try {
            byte[] metadata = manifest.read(4096);
            byte[] raw = file.read(LeadershipJournalCodec.MAX_FILE);
            if (metadata == null) {
                if (!initialize) {
                    throw new IOException("leadership store has not been explicitly initialized");
                }
                if (raw == null) {
                    image = new Image(cluster, storeId, 0, List.of(), List.of(), List.of());
                    file.replace(LeadershipJournalCodec.encode(image, LeadershipJournalCodec.MAGIC,
                            LeadershipJournalCodec.MAX_FILE));
                } else {
                    image = decode(raw);
                    if (image.imageRevision() != 0 || !image.records().isEmpty()
                            || !image.archived().isEmpty() || !image.verifiedNodes().isEmpty()) {
                        throw new IOException("used leadership journal cannot be reinitialized");
                    }
                }
                manifest.replace(LeadershipJournalCodec.encode(
                        new Manifest(cluster, storeId), LeadershipJournalCodec.MANIFEST_MAGIC, 4096));
            } else {
                Manifest identity = LeadershipJournalCodec.decode(
                        metadata, LeadershipJournalCodec.MANIFEST_MAGIC, 4096, Manifest.class);
                if (!cluster.equals(identity.clusterId()) || !storeId.equals(identity.storeId())) {
                    throw new IOException("leadership store identity mismatch");
                }
                image = decode(raw);
            }
        } catch (IOException | RuntimeException failure) {
            throw new ControlMetadataFailure("Unable to open authoritative leadership journal", failure);
        }
    }

    /**
     * Returns bounded immutable records for startup guard reconstruction and read projection.
     */
    public synchronized List<LeadershipTransferIntent> records() {
        checkOpen();
        return image.records();
    }

    /**
     * Returns persisted positive feature checks, usable only with a maintained deployment floor.
     */
    synchronized java.util.Set<NodeId> verifiedNodes() {
        checkOpen();
        return java.util.Set.copyOf(image.verifiedNodes());
    }

    /**
     * Forces actual positive feature observations before allowing them to survive a restart.
     */
    synchronized void verifyNodes(java.util.Set<NodeId> nodes) {
        checkOpen();
        var verified = new java.util.HashSet<>(image.verifiedNodes());
        if (verified.addAll(nodes)) {
            publish(image.records(), image.archived(),
                    verified.stream().sorted(java.util.Comparator.comparing(NodeId::value)).toList());
        }
    }

    synchronized void invalidateNode(NodeId node) {
        checkOpen();
        if (image.verifiedNodes().contains(node)) {
            publish(image.records(), image.archived(),
                    image.verifiedNodes().stream().filter(existing -> !existing.equals(node)).toList());
        }
    }

    public synchronized LeadershipTransferIntent get(UUID id) {
        checkOpen();
        return image.records().stream().filter(record -> record.identity().operationId().equals(id))
                .findFirst().orElseThrow(() -> new JournalLookupFailure(
                        image.archived().contains(id) ? JournalLookupFailure.Reason.ARCHIVED
                                : JournalLookupFailure.Reason.NOT_FOUND));
    }

    /**
     * Returns a retained preparation receipt, rejecting the same key with changed input.
     */
    public synchronized LeadershipTransferIntent existing(
            String principal, GroupId group, String keyHash, String inputDigest) {
        checkOpen();
        for (var record : image.records()) {
            TransferIdentity identity = record.identity();
            if (identity.principalId().equals(principal) && identity.groupId().equals(group)
                    && identity.prepareKeyHash().equals(keyHash)) {
                if (!identity.inputDigest().equals(inputDigest)) {
                    throw new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT);
                }
                return record;
            }
        }
        return null;
    }

    /**
     * Publishes preparation before scheduling any preparation RPC.
     */
    public synchronized void admit(LeadershipTransferIntent record) {
        admit(record, java.util.Set.of());
    }

    /**
     * Retains a settled child until its still-held parent has copied the proof.
     */
    synchronized void admit(LeadershipTransferIntent record, java.util.Set<UUID> protectedParents) {
        checkOpen();
        if (!record.identity().clusterId().equals(cluster)
                || record.revision() != 1 || !(record.stage() instanceof TransferStage.Preparing)
                || record.released() || record.recovery().attemptCount() != 0) {
            throw new IllegalArgumentException("invalid initial transfer intent");
        }
        try {
            if (LeadershipJournalCodec.recordSize(record) > LeadershipJournalCodec.MAX_RECORD - 1024) {
                throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
            }
        } catch (IOException tooLarge) {
            throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
        }
        if (image.archived().contains(record.identity().operationId())
                || image.records().stream().anyMatch(existing ->
                existing.identity().operationId().equals(record.identity().operationId())
                        || !existing.released() && existing.identity().groupId().equals(record.identity().groupId())
                        || existing.identity().principalId().equals(record.identity().principalId())
                        && existing.identity().groupId().equals(record.identity().groupId())
                        && existing.identity().prepareKeyHash().equals(record.identity().prepareKeyHash()))) {
            throw new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT);
        }
        List<LeadershipTransferIntent> records = new ArrayList<>(image.records());
        List<UUID> archived = new ArrayList<>(image.archived());
        if (records.size() >= MAX_RECORDS) {
            var disposable = records.stream().filter(LeadershipTransferIntent::released)
                    .filter(value -> value.identity().parentOperationId() == null
                            || !protectedParents.contains(value.identity().parentOperationId()))
                    .findFirst().orElseThrow(() -> new ControlFailure(ControlFailure.Code.BACKPRESSURE));
            records.remove(disposable);
            archived.add(disposable.identity().operationId());
            if (archived.size() > MAX_ARCHIVED) {
                archived.removeFirst();
            }
        }
        records.add(record);
        publish(records, archived);
    }

    /**
     * Forces a legal successor before its caller may send or release a Group guard.
     */
    public synchronized LeadershipTransferIntent update(
            UUID id, UnaryOperator<LeadershipTransferIntent> transition) {
        LeadershipTransferIntent before = get(id);
        LeadershipTransferIntent proposed = Objects.requireNonNull(transition.apply(before));
        validateSuccessor(before, proposed);
        if (before.equals(proposed)) {
            return before;
        }
        LeadershipTransferIntent after = proposed.toBuilder()
                .revision(Math.incrementExact(before.revision())).updatedAt(Instant.now().toString()).build();
        List<LeadershipTransferIntent> records = new ArrayList<>(image.records());
        records.set(records.indexOf(before), after);
        publish(records, image.archived());
        return after;
    }

    private static void validateSuccessor(LeadershipTransferIntent before, LeadershipTransferIntent after) {
        if (!before.identity().equals(after.identity()) || before.revision() != after.revision()
                || after.elapsedMillis() < before.elapsedMillis()
                || before.released() && !after.released()
                || before.stage().sendState().ordinal() > after.stage().sendState().ordinal()
                || before.stage().ticket() != null && !before.stage().ticket().equals(after.stage().ticket())
                || before.stage().executeKeyHash() != null
                && !before.stage().executeKeyHash().equals(after.stage().executeKeyHash())
                || before.stage() instanceof TransferStage.Finished && !before.stage().equals(after.stage())
                || before.stage() instanceof TransferStage.Preparing
                && after.stage() instanceof TransferStage.Executing
                || before.stage() instanceof TransferStage.Prepared && after.stage() instanceof TransferStage.Preparing
                || before.stage() instanceof TransferStage.Executing
                && !(after.stage() instanceof TransferStage.Executing || after.stage() instanceof TransferStage.Finished)) {
            throw new IllegalArgumentException("transfer transition would rewrite authoritative history");
        }
        var oldRecovery = before.recovery().election();
        var newRecovery = after.recovery().election();
        boolean safeRecoveryReplacement = oldRecovery != null && newRecovery != null
                && oldRecovery.fence().source() != null
                && oldRecovery.fence().source().kind()
                == io.hyperraft.core.leadership.TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER
                && oldRecovery.fence().proof(oldRecovery.ticket()) != null
                && newRecovery.sendState() == TransferStage.SendState.NOT_SENT
                && after.recovery().latest() != null
                && after.recovery().latest().mode() == TransferRecovery.Mode.REVALIDATE_TERM
                && after.recovery().latest().id().equals(newRecovery.ticket().recoveryAttemptId())
                && !after.recovery().latest().id().equals(oldRecovery.ticket().recoveryAttemptId());
        if (after.recovery().attemptCount() < before.recovery().attemptCount()
                || oldRecovery == null && newRecovery != null
                && newRecovery.sendState() != TransferStage.SendState.NOT_SENT
                || oldRecovery != null && (newRecovery == null
                || !safeRecoveryReplacement && (!oldRecovery.ticket().equals(newRecovery.ticket())
                || oldRecovery.sendState().ordinal() > newRecovery.sendState().ordinal()))) {
            throw new IllegalArgumentException("recovery transition would lose a possible election");
        }
    }

    private Image decode(byte[] bytes) throws IOException {
        Image loaded = LeadershipJournalCodec.decode(bytes, LeadershipJournalCodec.MAGIC,
                LeadershipJournalCodec.MAX_FILE, Image.class);
        if (!cluster.equals(loaded.clusterId()) || !storeId.equals(loaded.storeId())) {
            throw new IOException("leadership journal identity mismatch");
        }
        validateBounds(loaded);
        return loaded;
    }

    private void publish(List<LeadershipTransferIntent> records, List<UUID> archived) {
        publish(records, archived, image.verifiedNodes());
    }

    private void publish(List<LeadershipTransferIntent> records, List<UUID> archived, List<NodeId> verifiedNodes) {
        Image next = new Image(cluster, storeId, Math.incrementExact(image.imageRevision()),
                records, archived, verifiedNodes);
        byte[] bytes;
        try {
            validateBounds(next);
            bytes = LeadershipJournalCodec.encode(next, LeadershipJournalCodec.MAGIC,
                    LeadershipJournalCodec.MAX_FILE);
        } catch (IOException tooLarge) {
            throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
        }
        try {
            file.replace(bytes);
            image = next;
        } catch (IOException | RuntimeException uncertain) {
            poisoned = true;
            throw new ControlMetadataFailure("Leadership journal publication is uncertain", uncertain);
        }
    }

    private void checkOpen() {
        if (poisoned) {
            throw new ControlMetadataFailure("Leadership journal requires verified reopen");
        }
    }

    private static void validateBounds(Image image) throws IOException {
        if (image.imageRevision() < 0 || image.records().size() > MAX_RECORDS
                || image.archived().size() > MAX_ARCHIVED || image.verifiedNodes().size() > 10_000
                || new java.util.HashSet<>(image.verifiedNodes()).size() != image.verifiedNodes().size()
                || LeadershipJournalCodec.nodeEvidenceSize(image.verifiedNodes()) > 4 * 1024 * 1024) {
            throw new IOException("leadership journal bounds");
        }
        Map<UUID, LeadershipTransferIntent> ids = new LinkedHashMap<>();
        Map<GroupId, UUID> unresolved = new LinkedHashMap<>();
        var keys = new java.util.HashSet<PreparationKey>();
        for (var record : image.records()) {
            var identity = record.identity();
            if (!identity.clusterId().equals(image.clusterId())
                    || ids.put(identity.operationId(), record) != null
                    || image.archived().contains(identity.operationId())
                    || !keys.add(new PreparationKey(identity.principalId(), identity.groupId(),
                    identity.prepareKeyHash()))
                    || !record.released() && unresolved.put(
                    identity.groupId(), identity.operationId()) != null
                    || LeadershipJournalCodec.recordSize(record) > LeadershipJournalCodec.MAX_RECORD) {
                throw new IOException("leadership record identity, scope or size");
            }
        }
        if (new java.util.HashSet<>(image.archived()).size() != image.archived().size()) {
            throw new IOException("duplicate archived transfer id");
        }
    }

    record Image(ClusterId clusterId, UUID storeId, long imageRevision,
                 List<LeadershipTransferIntent> records, List<UUID> archived, List<NodeId> verifiedNodes) {
        Image {
            Objects.requireNonNull(clusterId);
            Objects.requireNonNull(storeId);
            records = List.copyOf(records);
            archived = List.copyOf(archived);
            verifiedNodes = List.copyOf(verifiedNodes);
        }
    }

    record Manifest(ClusterId clusterId, UUID storeId) {
        Manifest {
            Objects.requireNonNull(clusterId);
            Objects.requireNonNull(storeId);
        }
    }

    private record PreparationKey(String principal, GroupId group, String keyHash) {}

    /**
     * Distinguishes retained archive knowledge from an unknown identifier.
     */
    public static final class JournalLookupFailure extends RuntimeException {
        public enum Reason { ARCHIVED, NOT_FOUND }
        private final Reason reason;

        JournalLookupFailure(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }
}
