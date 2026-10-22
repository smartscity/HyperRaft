package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.file.AtomicControlFile;
import io.hyperraft.control.node.ControlMetadataFailure;
import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Owns forced S2 plan publication, binding, revision checks and restart exclusion.
 *
 * <p>The composition root holds the metadata directory's exclusive lock for this
 * object's complete lifetime. All methods run off Raft dispatchers. Ambiguous
 * publication poisons governance; prior verified reads remain available. Startup
 * restores guards and exhausts interrupted attempts, but sends no network requests.
 */
public final class RebalancePlanStore {
    private static final long RETENTION_MILLIS = 7L * 24 * 60 * 60 * 1000;
    private final Path blobs;
    private final AtomicControlFile root;
    private final ClusterId cluster;
    private final UUID authority;
    private final GovernanceReservations reservations;
    private final Map<UUID, PreparedRebalancePlan> plans = new HashMap<>();
    private RebalanceStoreImage image;
    private boolean poisoned;

    public RebalancePlanStore(Path directory, ClusterId cluster, UUID authority, boolean initialize,
                              GovernanceReservations reservations, long now) {
        this.cluster = Objects.requireNonNull(cluster);
        this.authority = Objects.requireNonNull(authority);
        this.reservations = Objects.requireNonNull(reservations);
        this.blobs = directory.resolve("rebalance-plans");
        this.root = new AtomicControlFile(directory, "rebalance-state.bin");
        var manifest = new AtomicControlFile(directory, "rebalance-store.manifest");
        try {
            byte[] identityBytes = manifest.read(4096);
            byte[] stateBytes = root.read(RebalancePlanCodec.MAX_STATE);
            if (identityBytes == null) {
                if (!initialize) {
                    throw new IOException("S2 store requires explicit first initialization");
                }
                if (stateBytes == null) {
                    image = new RebalanceStoreImage(cluster.value(), authority, 0, List.of(), List.of());
                    root.replace(RebalancePlanCodec.encode(image, RebalancePlanCodec.STATE_MAGIC,
                            RebalancePlanCodec.MAX_STATE));
                } else {
                    image = decode(stateBytes);
                    if (image.imageRevision() != 0 || !image.plans().isEmpty() || !image.operations().isEmpty()) {
                        throw new IOException("used S2 store cannot be reinitialized");
                    }
                }
                Files.createDirectories(blobs);
                AtomicControlFile.forceDirectory(directory);
                manifest.replace(RebalancePlanCodec.encode(
                        new Manifest(cluster.value(), authority, "S2", true),
                        RebalancePlanCodec.MANIFEST_MAGIC, 4096));
            } else {
                var metadata = RebalancePlanCodec.decode(identityBytes, RebalancePlanCodec.MANIFEST_MAGIC,
                        4096, Manifest.class);
                if (!metadata.clusterId().equals(cluster.value()) || !metadata.storeId().equals(authority)) {
                    throw new IOException("S2 authority mismatch");
                }
                image = decode(stateBytes);
                if (!Files.isDirectory(blobs)) {
                    throw new IOException("S2 blob directory is missing");
                }
            }
            loadPlans();
            validateBounds(image);
            for (var operation : image.operations()) {
                validateScope(operation, plan(operation.planId()));
                if (!operation.released()) {
                    reservations.restore(resources(operation), new OperationId(operation.operationId()),
                            GovernanceReservations.Layer.REBALANCE);
                }
            }
            var interrupted = image.operations().stream().map(operation -> {
                var next = operation.interrupted(now);
                return next.equals(operation) ? operation
                        : next.toBuilder().revision(Math.incrementExact(operation.revision())).build();
            }).toList();
            if (!interrupted.equals(image.operations())) {
                publish(image.next(image.plans(), interrupted));
            }
            collectOrphans();
        } catch (IOException | RuntimeException failure) {
            throw new ControlMetadataFailure("Unable to open authoritative S2 store", failure);
        }
    }

    public UUID authorityId() {
        return authority;
    }

    public synchronized boolean ready() {
        return !poisoned;
    }

    public synchronized PreparedRebalancePlan plan(UUID id) {
        var plan = plans.get(id);
        if (plan == null) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NOT_FOUND);
        }
        return plan;
    }

    public synchronized List<RebalanceExecutionIntent> operations() {
        return image.operations();
    }

    public synchronized RebalanceExecutionIntent operation(UUID id) {
        return image.operations().stream().filter(value -> value.operationId().equals(id)).findFirst()
                .orElseThrow(() -> new RebalancePlanFailure(RebalancePlanFailure.Reason.NOT_FOUND));
    }

    public synchronized RebalanceExecutionIntent bound(UUID planId) {
        var entry = index(planId);
        return entry.operationId() == null ? null : operation(entry.operationId());
    }

    /**
     * Resolves a retained creation key before repeating any remote preview scan.
     */
    public synchronized PreparedRebalancePlan existing(String principal, String keyHash, String requestDigest) {
        for (var entry : image.plans()) {
            if (entry.creatorId().equals(principal) && entry.createKeyHash().equals(keyHash)) {
                if (!entry.requestDigest().equals(requestDigest)) {
                    throw new RebalancePlanFailure(RebalancePlanFailure.Reason.KEY_CONFLICT);
                }
                return plan(entry.planId());
            }
        }
        return null;
    }

    /**
     * Forces the immutable blob before the root grants it executable identity.
     */
    public synchronized PreparedRebalancePlan create(PreparedRebalancePlan plan, String keyHash,
                                                       String requestDigest, long now) {
        checkOpen();
        var prior = existing(plan.creatorId(), keyHash, requestDigest);
        if (prior != null) {
            return prior;
        }
        if (!plan.clusterId().equals(cluster.value()) || plans.containsKey(plan.planId())) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_MISMATCH);
        }
        reclaim(now, image.plans().size() >= 1000);
        if (image.plans().size() >= 1000) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_STORE_FULL);
        }
        byte[] encoded;
        String digest;
        try {
            digest = RebalancePlanCodec.digest(plan);
            encoded = RebalancePlanCodec.encode(new PlanBlob(plan, digest), RebalancePlanCodec.PLAN_MAGIC,
                    RebalancePlanCodec.MAX_PLAN);
        } catch (IOException | IllegalArgumentException excessive) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_STORE_FULL);
        }
        var entries = new ArrayList<>(image.plans());
        entries.add(new RebalancePlanIndex(plan.planId(), digest, plan.creatorId(), keyHash, requestDigest,
                plan.createdAt(), plan.expiresAt(), encoded.length, null));
        var next = image.next(entries, image.operations());
        byte[] state = encodeRoot(next);
        try {
            blobFile(plan.planId()).replace(encoded);
            root.replace(state);
            plans.put(plan.planId(), plan);
            image = next;
        } catch (IOException | RuntimeException uncertain) {
            fail(uncertain);
        }
        return plan;
    }

    /**
     * Atomically consumes a plan and publishes its first Group guard exactly once.
     *
     * <p>The caller completes authorization and bounded remote preflight first.
     * An existing plan binding wins over a different request key or principal;
     * adapters must authorize that lookup before disclosing the operation.
     */
    public synchronized RebalanceExecutionIntent admit(UUID planId, String digest, long revision,
                                                        String principal, String keyHash, long now) {
        checkOpen();
        var plan = plan(planId);
        var entry = index(planId);
        if (!entry.digest().equals(digest) || plan.planRevision() != revision) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_MISMATCH);
        }
        if (entry.operationId() != null) {
            return operation(entry.operationId());
        }
        for (var operation : image.operations()) {
            if (operation.principalId().equals(principal) && operation.executeKeyHash().equals(keyHash)) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.KEY_CONFLICT);
            }
        }
        if (plan.expiresAt() <= now) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_EXPIRED);
        }
        if (plan.eligibility() != PreparedRebalancePlan.Eligibility.EXECUTABLE) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_BLOCKED);
        }
        // Reclaim only other safely ended plans; never remove this preflight candidate.
        if (image.operations().size() >= 128) {
            reclaim(now, true, planId);
        }
        if (image.operations().size() >= 128) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_STORE_FULL);
        }
        UUID operationId = UUID.randomUUID();
        var attempt = new RebalanceAttempt(UUID.randomUUID(), 1, RebalanceAttempt.Mode.EXECUTE,
                keyHash, principal, 0, now, Math.addExact(now, plan.executionBudget().totalMillis()), 0, false);
        var operation = new RebalanceExecutionIntent(operationId, planId, digest, principal, keyHash,
                1, now, now, RebalanceExecutionIntent.Status.RUNNING, "ACCEPTED",
                0, plan.groupOrder().getFirst(), new RebalanceStage.Ready(),
                RebalanceProgress.empty(), attempt, List.of(), null, null);
        var entries = new ArrayList<>(image.plans());
        entries.set(entries.indexOf(entry), entry.bind(operationId));
        var operations = new ArrayList<>(image.operations());
        operations.add(operation);
        var next = image.next(entries, operations);
        reserveEvidence(next, operation, plan);
        reservations.admitDurable(resources(operation), new OperationId(operationId),
                GovernanceReservations.Layer.REBALANCE, () -> publish(next));
        return operation;
    }

    /**
     * Publishes one revision-checked legal successor and its guard change in one root image.
     */
    public synchronized RebalanceExecutionIntent update(UUID id, long expectedRevision,
                                                        UnaryOperator<RebalanceExecutionIntent> transition) {
        checkOpen();
        var before = operation(id);
        if (before.revision() != expectedRevision) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REVISION_CONFLICT);
        }
        var proposed = Objects.requireNonNull(transition.apply(before));
        if (proposed.equals(before)) {
            return before;
        }
        var plan = plan(before.planId());
        RebalanceIntentTransitions.validate(before, proposed, plan);
        var after = proposed.toBuilder().revision(Math.incrementExact(before.revision())).build();
        validateScope(after, plan);
        var operations = new ArrayList<>(image.operations());
        operations.set(operations.indexOf(before), after);
        var next = image.next(image.plans(), operations);
        if (after.stage() instanceof RebalanceStage.Admin admin
                && !(admin.step() instanceof RebalanceStep.Settled)
                || after.stage() instanceof RebalanceStage.Transfer transfer && transfer.proof() == null) {
            reserveEvidence(next, after, plan);
        }
        reservations.transitionDurable(resources(before), resources(after), new OperationId(id),
                GovernanceReservations.Layer.REBALANCE, () -> publish(next));
        return after;
    }

    private Set<ControlResource> resources(RebalanceExecutionIntent operation) {
        if (operation.released()) {
            return Set.of();
        }
        var result = new java.util.HashSet<ControlResource>();
        result.add(new ControlResource.Group(cluster, new GroupId(operation.guardedGroup())));
        var target = plan(operation.planId()).target(operation.guardedGroup());
        // Reserve actual receiver Nodes for this Group's complete move, including
        // catch-up between steps. Unknown outcomes keep these claims until settled.
        var before = plan(operation.planId()).dependencies().groups().stream()
                .filter(group -> group.groupId().equals(operation.guardedGroup())).findFirst().orElseThrow();
        var receivers = new java.util.HashSet<>(target.prepareNodes());
        target.voters().stream().filter(node -> !before.voters().contains(node)).forEach(receivers::add);
        target.learners().stream().filter(node -> !before.learners().contains(node)
                && !before.voters().contains(node)).forEach(receivers::add);
        receivers.forEach(node -> result.add(new ControlResource.Node(cluster, new io.hyperraft.core.identity.NodeId(node))));
        return Set.copyOf(result);
    }

    private RebalancePlanIndex index(UUID id) {
        return image.plans().stream().filter(value -> value.planId().equals(id)).findFirst()
                .orElseThrow(() -> new RebalancePlanFailure(RebalancePlanFailure.Reason.NOT_FOUND));
    }

    private RebalanceStoreImage decode(byte[] bytes) throws IOException {
        var loaded = RebalancePlanCodec.decode(bytes, RebalancePlanCodec.STATE_MAGIC,
                RebalancePlanCodec.MAX_STATE, RebalanceStoreImage.class);
        if (!loaded.clusterId().equals(cluster.value()) || !loaded.storeId().equals(authority)) {
            throw new IOException("S2 root identity mismatch");
        }
        return loaded;
    }

    private void loadPlans() throws IOException {
        for (var entry : image.plans()) {
            byte[] raw = blobFile(entry.planId()).read(RebalancePlanCodec.MAX_PLAN);
            var blob = RebalancePlanCodec.decode(raw, RebalancePlanCodec.PLAN_MAGIC,
                    RebalancePlanCodec.MAX_PLAN, PlanBlob.class);
            if (raw.length != entry.blobBytes() || !blob.digest().equals(entry.digest())
                    || !blob.plan().planId().equals(entry.planId())
                    || !blob.plan().creatorId().equals(entry.creatorId())
                    || !blob.plan().clusterId().equals(cluster.value())
                    || blob.plan().createdAt() != entry.createdAt() || blob.plan().expiresAt() != entry.expiresAt()) {
                throw new IOException("S2 root and blob disagree");
            }
            plans.put(entry.planId(), blob.plan());
        }
    }

    private byte[] encodeRoot(RebalanceStoreImage next) {
        try {
            validateBounds(next);
            return RebalancePlanCodec.encode(next, RebalancePlanCodec.STATE_MAGIC, RebalancePlanCodec.MAX_STATE);
        } catch (IOException excessive) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_STORE_FULL);
        }
    }

    private void publish(RebalanceStoreImage next) {
        byte[] bytes = encodeRoot(next);
        try {
            root.replace(bytes);
            image = next;
        } catch (IOException | RuntimeException uncertain) {
            fail(uncertain);
        }
    }

    private void reserveEvidence(RebalanceStoreImage next, RebalanceExecutionIntent operation,
                                 PreparedRebalancePlan plan) {
        try {
            long reserve = evidenceReserve(plan);
            long other = next.operations().stream().filter(value -> !value.released()
                            && !value.operationId().equals(operation.operationId()))
                    .mapToLong(value -> evidenceReserve(plan(value.planId()))).sum();
            if (RebalancePlanCodec.size(operation) + reserve > RebalancePlanCodec.MAX_PLAN
                    || RebalancePlanCodec.size(next) + reserve + other > RebalancePlanCodec.MAX_STATE - 16) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_STORE_FULL);
            }
        } catch (IOException excessive) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_STORE_FULL);
        }
    }

    private static long evidenceReserve(PreparedRebalancePlan plan) {
        // Full evidence contains multiple bounded membership snapshots plus tickets
        // and an optional S1 child. Reserve before send, not after receiving proof.
        int longest = plan.dependencies().nodes().stream().mapToInt(node -> node.nodeId().length()).max().orElse(1);
        return 64L * 1024 + 12L * 256 * (6L * longest + 32);
    }

    private static void validateBounds(RebalanceStoreImage root) throws IOException {
        for (var operation : root.operations()) {
            if (RebalancePlanCodec.size(operation) > RebalancePlanCodec.MAX_PLAN) {
                throw new IOException("S2 operation record exceeds one MiB");
            }
        }
    }

    private void validateScope(RebalanceExecutionIntent operation, PreparedRebalancePlan plan) {
        if (operation.groupIndex() > plan.groupOrder().size()
                || !operation.progress().completedGroups().equals(plan.groupOrder().subList(0, operation.groupIndex()))
                || !plan.scope().containsAll(operation.progress().transferConsumedGroups())
                || operation.progress().transferConsumedGroups().stream()
                .anyMatch(group -> plan.target(group).transferPolicy().maximum() == 0)
                || operation.guardedGroup() != null && (operation.groupIndex() == plan.groupOrder().size()
                || !operation.guardedGroup().equals(plan.groupOrder().get(operation.groupIndex())))
                || operation.status() == RebalanceExecutionIntent.Status.COMPLETED
                && operation.groupIndex() != plan.groupOrder().size()) {
            throw new IllegalArgumentException("S2 intent exceeds immutable plan");
        }
        if (operation.stage() instanceof RebalanceStage.Admin admin
                && (!admin.step().intent().authorityId().equals(authority)
                || !admin.step().intent().clusterId().equals(cluster))) {
            throw new IllegalArgumentException("step authority differs from Control store");
        }
    }

    private void reclaim(long now, boolean pressure) {
        reclaim(now, pressure, null);
    }

    private void reclaim(long now, boolean pressure, UUID retainedPlan) {
        var disposable = image.plans().stream().filter(entry -> {
            if (entry.planId().equals(retainedPlan)) {
                return false;
            }
            if (entry.operationId() == null) {
                return entry.expiresAt() <= now;
            }
            var operation = operation(entry.operationId());
            return operation.released() && (pressure || now - operation.updatedAt() >= RETENTION_MILLIS);
        }).map(RebalancePlanIndex::planId).collect(java.util.stream.Collectors.toSet());
        if (disposable.isEmpty()) {
            return;
        }
        var next = image.next(image.plans().stream().filter(entry -> !disposable.contains(entry.planId())).toList(),
                image.operations().stream().filter(value -> !disposable.contains(value.planId())).toList());
        // Consumed plan and operation disappear together; no executable candidate
        // is resurrected by retention or pressure reclamation.
        publish(next);
        disposable.forEach(plans::remove);
        try {
            for (UUID id : disposable) {
                Files.deleteIfExists(blobs.resolve(id + ".bin"));
            }
            AtomicControlFile.forceDirectory(blobs);
        } catch (IOException uncertain) {
            fail(uncertain);
        }
    }

    private void collectOrphans() throws IOException {
        try (var files = Files.list(blobs)) {
            for (var file : files.toList()) {
                String name = file.getFileName().toString();
                if (name.matches("[0-9a-f-]{36}\\.bin(\\.tmp)?")) {
                    UUID id = UUID.fromString(name.substring(0, 36));
                    if (!plans.containsKey(id) || name.endsWith(".tmp")) {
                        Files.delete(file);
                    }
                } else {
                    throw new IOException("unexpected entry in S2 blob directory");
                }
            }
        }
        AtomicControlFile.forceDirectory(blobs);
    }

    private AtomicControlFile blobFile(UUID id) {
        return new AtomicControlFile(blobs, id + ".bin");
    }

    private void checkOpen() {
        if (poisoned) {
            throw new ControlMetadataFailure("S2 publication requires verified store recovery");
        }
    }

    private void fail(Exception failure) {
        poisoned = true;
        reservations.failClosed();
        throw new ControlMetadataFailure("S2 publication is uncertain; new governance is disabled", failure);
    }

    private record Manifest(String clusterId, UUID storeId, String feature, boolean initialized) {
        private Manifest {
            Objects.requireNonNull(clusterId);
            Objects.requireNonNull(storeId);
            if (!"S2".equals(feature) || !initialized) {
                throw new IllegalArgumentException("invalid S2 manifest");
            }
        }
    }

    record PlanBlob(PreparedRebalancePlan plan, String digest) {
        PlanBlob {
            Objects.requireNonNull(plan);
            if (!RebalancePlanCodec.digest(plan).equals(digest)) {
                throw new IllegalArgumentException("S2 plan digest mismatch");
            }
        }
    }
}
