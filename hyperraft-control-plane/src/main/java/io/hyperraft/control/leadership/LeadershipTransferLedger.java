package io.hyperraft.control.leadership;

import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Couples authoritative transfer publication with the shared governance claim.
 *
 * <p>Startup restores claims before finishing abandoned local tasks. It sends
 * no RPC and resets no execute budget. The composition root holds the metadata
 * lock and has terminated every sender from the previous process lifetime.
 */
final class LeadershipTransferLedger {
    /**
     * Captures intent and admission under the ledger's publication monitor.
     */
    record ViewSnapshot(LeadershipTransferIntent intent, UUID blocker) {
    }

    private final LeadershipTransferJournal journal;
    private final GovernanceReservations reservations;
    private final UUID processIncarnation = UUID.randomUUID();
    private final LeadershipHistory history = new LeadershipHistory();

    LeadershipTransferLedger(LeadershipTransferJournal journal, GovernanceReservations reservations) {
        this.journal = Objects.requireNonNull(journal);
        this.reservations = Objects.requireNonNull(reservations);
        for (var record : journal.records()) {
            history.append(record, true);
            if (!record.released()) {
                reservations.restore(scope(record), owner(record), GovernanceReservations.Layer.LEADERSHIP);
            }
        }
        for (var record : journal.records()) {
            if (!record.stage().status().terminal() || record.recovery().active()) {
                update(record.identity().operationId(), before -> {
                    var next = before.finish(before.stage().sendState() == TransferStage.SendState.NOT_SENT
                            ? TransferStage.Result.REJECTED : TransferStage.Result.UNKNOWN_OUTCOME,
                            TransferReason.CONTROL_RESTARTED);
                    if (before.recovery().active()) {
                        var recovery = before.recovery();
                        var attempt = recovery.latest();
                        next = next.toBuilder().recovery(new TransferRecovery(recovery.election(),
                                new TransferRecovery.Attempt(attempt.id(), attempt.keyHash(), attempt.mode(),
                                        TransferRecovery.State.FINISHED, attempt.startedAt(),
                                        attempt.elapsedMillis(), TransferReason.CONTROL_RESTARTED),
                                recovery.attemptCount())).build();
                    }
                    return next;
                });
            }
        }
    }

    synchronized LeadershipTransferIntent admit(ClusterId cluster, GroupId group, NodeId target,
                                                String principal, String key, UUID parent, UUID child) {
        if ((parent == null) != (child == null)) {
            throw new IllegalArgumentException("parent and predetermined child identity required together");
        }
        String digest = TransferIntent.digest(cluster, group, target, TransferPurpose.TRANSFER);
        String keyHash = keyHash(key);
        var existing = journal.existing(principal, group, keyHash, digest);
        if (existing != null) {
            if (!Objects.equals(parent, existing.identity().parentOperationId())
                    || child != null && !child.equals(existing.identity().operationId())) {
                throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
            }
            return existing;
        }
        String now = Instant.now().toString();
        var identity = TransferIdentity.builder().operationId(child == null ? UUID.randomUUID() : child).clusterId(cluster)
                .groupId(group).target(target).principalId(principal).prepareKeyHash(keyHash)
                .inputDigest(digest).submittedAt(now).processIncarnation(processIncarnation)
                .parentOperationId(parent).build();
        var record = LeadershipTransferIntent.builder().identity(identity).stage(new TransferStage.Preparing())
                .fence(TransferFence.empty()).resolution(LeadershipTransferIntent.Resolution.UNRESOLVED)
                .recovery(TransferRecovery.empty()).revision(1).elapsedMillis(0).updatedAt(now).build();
        if (parent == null) {
            reservations.admitDurable(scope(record), owner(record), GovernanceReservations.Layer.LEADERSHIP,
                    () -> journal.admit(record, protectedParents()));
        } else {
            reservations.admitDelegatedDurable(scope(record), owner(record),
                    GovernanceReservations.Layer.REBALANCE, GovernanceReservations.Layer.LEADERSHIP,
                    () -> journal.admit(record, protectedParents()));
        }
        history.retain(journal.records().stream().map(value -> value.identity().operationId())
                .collect(java.util.stream.Collectors.toSet()));
        history.append(record, false);
        return record;
    }

    private java.util.Set<UUID> protectedParents() {
        return reservations.owners(GovernanceReservations.Layer.REBALANCE).stream()
                .map(OperationId::value).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    synchronized LeadershipTransferIntent update(
            UUID id, UnaryOperator<LeadershipTransferIntent> transition) {
        var before = journal.get(id);
        if (before.released()) {
            throw new TransferControlFailure(TransferReason.PRECONDITION_CHANGED);
        }
        var proposed = transition.apply(before);
        Runnable publication = () -> journal.update(id, ignored -> proposed);
        if (proposed.released()) {
            reservations.releaseDurable(scope(before), owner(before), GovernanceReservations.Layer.LEADERSHIP,
                    publication);
        } else {
            reservations.updateDurable(scope(before), owner(before), GovernanceReservations.Layer.LEADERSHIP,
                    publication);
        }
        var published = journal.get(id);
        history.append(published, !currentProcess(published));
        return published;
    }

    LeadershipTransferIntent get(UUID id) {
        return journal.get(id);
    }

    List<LeadershipTransferIntent> records() {
        return journal.records();
    }

    io.hyperraft.control.operation.OperationHistory history(UUID id) {
        return history.get(id);
    }

    /**
     * Prevents a view from combining an old intent with a later admission release.
     */
    synchronized ViewSnapshot snapshot(UUID id) {
        var record = journal.get(id);
        var holder = reservations.holder(scope(record).iterator().next());
        return new ViewSnapshot(record, holder == null ? null : holder.value());
    }

    void requireParent(LeadershipTransferIntent record, UUID parent) {
        if (parent == null || !parent.equals(record.identity().parentOperationId())) {
            throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
        }
        reservations.requireClaim(scope(record), owner(record), GovernanceReservations.Layer.REBALANCE);
    }

    boolean currentProcess(LeadershipTransferIntent intent) {
        return processIncarnation.equals(intent.identity().processIncarnation());
    }

    Set<NodeId> verifiedNodes() {
        return journal.verifiedNodes();
    }

    synchronized void verifyNodes(UUID operationId, Set<NodeId> nodes) {
        var record = journal.get(operationId);
        reservations.updateDurable(scope(record), owner(record), GovernanceReservations.Layer.LEADERSHIP,
                () -> journal.verifyNodes(nodes));
    }

    synchronized void invalidateNode(UUID operationId, NodeId node) {
        var record = journal.get(operationId);
        reservations.updateDurable(scope(record), owner(record), GovernanceReservations.Layer.LEADERSHIP,
                () -> journal.invalidateNode(node));
    }

    static String keyHash(String key) {
        if (key == null || key.isBlank() || key.length() > 128) {
            throw new IllegalArgumentException("invalid idempotency key");
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Set<ControlResource> scope(LeadershipTransferIntent record) {
        return Set.of(new ControlResource.Group(record.identity().clusterId(), record.identity().groupId()));
    }

    private static OperationId owner(LeadershipTransferIntent record) {
        return new OperationId(record.identity().parentOperationId() == null
                ? record.identity().operationId() : record.identity().parentOperationId());
    }
}
