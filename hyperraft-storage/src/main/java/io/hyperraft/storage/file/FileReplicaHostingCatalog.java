package io.hyperraft.storage.file;

import io.hyperraft.core.governance.AdminStepInput;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepTicket;
import io.hyperraft.core.governance.AdminStepVersions;
import io.hyperraft.core.governance.HostingMutation;
import io.hyperraft.core.governance.HostingState;
import io.hyperraft.core.governance.HostingVersion;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.Member;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.MembershipRole;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Owns durable local hosting publication, including governed v2 attribution.
 *
 * <p>The lifecycle owner calls this catalog off the Raft dispatcher. Entire
 * images are encoded, forced and atomically replaced before memory changes.
 * An ambiguous storage failure closes further publication. Actual Membership
 * and Replica readiness remain owned by their Raft and lifecycle components.
 */
public final class FileReplicaHostingCatalog implements AutoCloseable {
    private enum Phase { NEW, READY, FAILED, CLOSED }
    private final AtomicStorageFile file;
    private final NodeId local;
    private final NodeStorageDirectory directory;
    private final HostingCatalogEnrollment enrollment;
    private HostingCatalogImage image;
    private Phase phase;

    public FileReplicaHostingCatalog(Path root, NodeId local) {
        this(root, local, null);
    }

    /**
     * Opens managed storage with explicit initialization/migration and exclusive ownership.
     */
    public FileReplicaHostingCatalog(Path root, ClusterId cluster, NodeId local,
                                     UUID authority, boolean initialize) {
        this(root, local, new HostingCatalogEnrollment(NodeStorageDirectory.at(root, local),
                cluster, local, authority, initialize));
    }

    private FileReplicaHostingCatalog(Path root, NodeId local, HostingCatalogEnrollment enrollment) {
        this.local = Objects.requireNonNull(local, "local");
        this.enrollment = enrollment;
        directory = NodeStorageDirectory.at(root, local);
        file = directory.file("replica-hosting.data");
        try {
            var recovered = file.exists() ? HostingCatalogCodec.decode(
                    file.read(HostingCatalogCodec.MAX_BYTES), local) : null;
            if (enrollment == null && (directory.file("replica-hosting.identity").exists()
                    || recovered != null && recovered.formatVersion() != 1)) {
                throw new IllegalStateException("managed hosting requires governed-mode configuration");
            }
            image = enrollment == null ? recovered : enrollment.open(recovered);
            phase = image == null ? Phase.NEW : Phase.READY;
            if (enrollment != null && image != null) {
                if (!image.equals(recovered)) {
                    file.replace(HostingCatalogCodec.encode(image));
                }
                enrollment.activate(image);
            }
        } catch (RuntimeException failure) {
            if (enrollment != null) {
                enrollment.close();
            }
            throw failure;
        }
    }

    public synchronized Map<GroupId, HostingSeed> initialize(Map<GroupId, Membership> configured) {
        return initialize(configured, Set.of());
    }

    /**
     * Imports static seeds only on first initialization and completes authorized tombstone cleanup.
     *
     * <p>Existing catalog records always supersede static configuration. Managed
     * recovery finishes an already durable Destroy; it never admits a new action.
     */
    public synchronized Map<GroupId, HostingSeed> initialize(
            Map<GroupId, Membership> configured, Set<GroupId> typedGroups) {
        Objects.requireNonNull(configured, "configured");
        Objects.requireNonNull(typedGroups, "typedGroups");
        if (!configured.keySet().containsAll(typedGroups)) {
            throw new IllegalArgumentException("typed Group outside configuration");
        }
        if (phase == Phase.NEW) {
            Map<GroupId, HostingCatalogRecord> initial = new HashMap<>();
            configured.forEach((group, membership) -> {
                Objects.requireNonNull(group);
                Objects.requireNonNull(membership);
                initial.put(group, new HostingCatalogRecord(true, typedGroups.contains(group),
                        new GroupMembershipConfig(membership.asGroupMembership().configuration().voters(),
                                membership.asGroupMembership().configuration().learners()),
                        membership.configurationLogIndex(), null,
                        enrollment != null && membership.configurationLogIndex() == 0, -1));
            });
            var first = enrollment == null
                    ? new HostingCatalogImage(1, null, local, null, initial) : enrollment.initial(initial);
            publish(first);
            if (enrollment != null) {
                try {
                    enrollment.activate(first);
                } catch (RuntimeException failure) {
                    phase = Phase.FAILED;
                    throw failure;
                }
            }
        }
        requireReady();
        if (enrollment != null) {
            for (var entry : image.records().entrySet()) {
                if (!entry.getValue().active()) {
                    purgeRemoved(entry.getKey());
                }
            }
        }
        return hosted();
    }

    public synchronized Map<GroupId, HostingSeed> hosted() {
        requireReady();
        Map<GroupId, HostingSeed> active = new LinkedHashMap<>();
        image.records().forEach((group, record) -> {
            if (record.active()) {
                active.put(group, new HostingSeed(record.seed(), record.configurationLogIndex(),
                        record.admissionAfterConfigurationIndex()));
            }
        });
        return Map.copyOf(active);
    }

    public synchronized boolean ensure(GroupId groupId, GroupMembershipConfig seed) {
        return ensure(groupId, seed, false);
    }

    /**
     * Preserves the v1 embedded API only for unmanaged catalogs.
     */
    public synchronized boolean ensure(GroupId groupId, GroupMembershipConfig seed, boolean typed) {
        requireLegacy();
        learner(seed);
        var existing = image.records().get(groupId);
        if (existing != null && existing.active()) {
            return false;
        }
        if (existing != null) {
            purgeRemoved(groupId);
        }
        replace(groupId, new HostingCatalogRecord(true, typed, seed, 0, null));
        return true;
    }

    public synchronized boolean tombstone(GroupId groupId) {
        requireLegacy();
        var record = image.records().get(groupId);
        if (record == null || !record.active()) {
            return false;
        }
        replace(groupId, new HostingCatalogRecord(false, record.typed(),
                record.seed(), record.configurationLogIndex(), null,
                record.genesisVerified(), record.admissionAfterConfigurationIndex()));
        return true;
    }

    /**
     * Reserves exact publication size before the owner accepts an action.
     *
     * <p>No file or hosting change occurs. Start must repeat these checks because
     * another Group's accepted hosting change advances the same catalog revision.
     */
    public synchronized void validatePreparation(AdminStepIntent intent, boolean typed) {
        AdminStepTicket capacityTicket = AdminStepTicket.issued(intent, Long.MAX_VALUE);
        requireGoverned(intent, capacityTicket);
        HostingCatalogCodec.encode(proposed(intent, capacityTicket, typed));
    }

    /**
     * Forces HOSTED and its step attribution before Replica construction may begin.
     */
    public synchronized void ensureGoverned(AdminStepIntent intent, AdminStepTicket ticket, boolean typed) {
        requireGoverned(intent, ticket);
        if (!(intent.actionInput() instanceof AdminStepInput.Ensure)) {
            throw new IllegalArgumentException("Ensure input required");
        }
        var next = proposed(intent, ticket, typed);
        if (removed(intent.groupId())) {
            purgeRemoved(intent.groupId());
            requireGoverned(intent, ticket);
        }
        publish(next);
    }

    /**
     * Forces TOMBSTONED and attribution before Replica detach or directory deletion.
     */
    public synchronized void tombstoneGoverned(AdminStepIntent intent, AdminStepTicket ticket) {
        requireGoverned(intent, ticket);
        if (!(intent.actionInput() instanceof AdminStepInput.Destroy)) {
            throw new IllegalArgumentException("Destroy input required");
        }
        publish(proposed(intent, ticket, false));
    }

    public synchronized HostingView observe(GroupId group) {
        requireReady();
        var record = image.records().get(group);
        HostingState state = record == null ? HostingState.ABSENT : record.state();
        return new HostingView(image.version(), state, record == null ? null : record.lastMutation(),
                state != HostingState.HOSTED && Files.exists(directory.replica(group).path()));
    }

    /**
     * Returns only an attested index-zero replay seed, never a current configuration guess.
     */
    public synchronized GroupMembershipConfig genesis(GroupId group) {
        requireReady();
        var record = image.records().get(group);
        return record != null && record.active() && record.genesisVerified() ? record.seed() : null;
    }

    public boolean governed() {
        return enrollment != null;
    }

    public synchronized boolean removed(GroupId groupId) {
        requireReady();
        var record = image.records().get(groupId);
        return record != null && !record.active();
    }

    public synchronized boolean typed(GroupId groupId) {
        requireReady();
        var record = image.records().get(groupId);
        if (record == null || !record.active()) {
            throw new IllegalArgumentException("Group is not locally hosted");
        }
        return record.typed();
    }

    /**
     * Completes authorized cleanup, then forces CLEANED with original Destroy provenance.
     *
     * <p>The caller must already have detached the Replica. Failure retains its
     * durable tombstone; normal startup may finish cleanup before opening admission.
     */
    public synchronized void purgeRemoved(GroupId groupId) {
        requireReady();
        var record = image.records().get(groupId);
        if (record == null || record.active()) {
            throw new IllegalStateException("Group is not durably tombstoned");
        }
        Path group = directory.replica(groupId).path();
        try {
            if (Files.exists(group)) {
                Files.walkFileTree(group, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                        Files.delete(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path path, IOException failure) throws IOException {
                        if (failure != null) {
                            throw failure;
                        }
                        Files.delete(path);
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            try (FileChannel node = FileChannel.open(directory.path(), StandardOpenOption.READ)) {
                node.force(true);
            }
        } catch (IOException failure) {
            phase = Phase.FAILED;
            throw new StorageIoFailure("unable to purge removed Replica " + groupId, failure);
        }
        if (record.lastMutation() != null && record.lastMutation().effect() != HostingMutation.Effect.CLEANED) {
            long revision = image.version().next().catalogRevision();
            replace(groupId, new HostingCatalogRecord(false, record.typed(), record.seed(),
                    record.configurationLogIndex(), record.lastMutation().cleaned(revision),
                    record.genesisVerified(), record.admissionAfterConfigurationIndex()));
        }
    }

    private HostingCatalogImage proposed(AdminStepIntent intent, AdminStepTicket ticket, boolean typed) {
        var nextVersion = image.version().next();
        var records = new HashMap<>(image.records());
        var existing = records.get(intent.groupId());
        HostingCatalogRecord next;
        if (intent.actionInput() instanceof AdminStepInput.Ensure ensure) {
            if (existing != null && (existing.active() || existing.lastMutation() != null
                    && existing.lastMutation().effect() != HostingMutation.Effect.CLEANED)) {
                throw new HostingCatalogFailure(HostingCatalogFailure.Reason.PRECONDITION_CHANGED);
            }
            next = new HostingCatalogRecord(true, typed, ensure.seed(), 0,
                    HostingMutation.of(ticket, HostingMutation.Effect.HOSTED, nextVersion.catalogRevision()),
                    true, ensure.admissionAfterConfigurationIndex());
        } else if (intent.actionInput() instanceof AdminStepInput.Destroy) {
            if (existing == null || !existing.active()) {
                throw new HostingCatalogFailure(HostingCatalogFailure.Reason.PRECONDITION_CHANGED);
            }
            next = new HostingCatalogRecord(false, existing.typed(), existing.seed(),
                    existing.configurationLogIndex(), HostingMutation.of(ticket,
                    HostingMutation.Effect.TOMBSTONED, nextVersion.catalogRevision()),
                    existing.genesisVerified(), existing.admissionAfterConfigurationIndex());
        } else {
            throw new IllegalArgumentException("hosting action required");
        }
        records.put(intent.groupId(), next);
        return new HostingCatalogImage(2, image.clusterId(), local, nextVersion, records);
    }

    private void requireGoverned(AdminStepIntent intent, AdminStepTicket ticket) {
        requireReady();
        if (enrollment == null) {
            throw new HostingCatalogFailure(HostingCatalogFailure.Reason.GOVERNANCE_NOT_ENABLED);
        }
        enrollment.authorize(intent, ticket);
        var actual = observe(intent.groupId());
        if (!(ticket.expectedVersions() instanceof AdminStepVersions.Hosting expected)
                || !expected.version().equals(actual.version()) || expected.state() != actual.state()
                || actual.state() == HostingState.ABSENT && actual.cleanupPending()) {
            throw new HostingCatalogFailure(HostingCatalogFailure.Reason.PRECONDITION_CHANGED);
        }
    }

    private void learner(GroupMembershipConfig seed) {
        if (!seed.learners().contains(local) || seed.voters().contains(local)) {
            throw new IllegalArgumentException("new local Replica must start as Learner");
        }
    }

    private void replace(GroupId group, HostingCatalogRecord record) {
        var records = new HashMap<>(image.records());
        records.put(group, record);
        publish(new HostingCatalogImage(image.formatVersion(), image.clusterId(), local,
                image.version() == null ? null : image.version().next(), records));
    }

    private void publish(HostingCatalogImage next) {
        byte[] encoded = HostingCatalogCodec.encode(next);
        try {
            file.replace(encoded);
        } catch (RuntimeException failure) {
            phase = Phase.FAILED;
            throw failure;
        }
        image = next;
        phase = Phase.READY;
    }

    private void requireLegacy() {
        requireReady();
        if (enrollment != null) {
            throw new HostingCatalogFailure(HostingCatalogFailure.Reason.GOVERNANCE_NOT_ENABLED);
        }
    }

    private void requireReady() {
        if (phase != Phase.READY) {
            throw new HostingCatalogFailure(HostingCatalogFailure.Reason.STORAGE_UNAVAILABLE);
        }
    }

    @Override
    public synchronized void close() {
        if (phase != Phase.CLOSED) {
            phase = Phase.CLOSED;
            if (enrollment != null) {
                enrollment.close();
            }
        }
    }

    /**
     * Local hosting facts; a null version means an unmanaged v1 catalog.
     */
    public record HostingView(HostingVersion version, HostingState state,
                              HostingMutation lastMutation, boolean cleanupPending) {}

    /**
     * Bootstrap-only local seed retained for recovery of the Group's own log.
     */
    public record HostingSeed(GroupMembershipConfig membership, long configurationLogIndex,
                              long admissionAfterConfigurationIndex) {
        public HostingSeed(GroupMembershipConfig membership, long configurationLogIndex) {
            this(membership, configurationLogIndex, -1);
        }
        public HostingSeed {
            Objects.requireNonNull(membership, "membership");
            if (configurationLogIndex < 0 || admissionAfterConfigurationIndex < -1) {
                throw new IllegalArgumentException("configurationLogIndex");
            }
        }

        /**
         * Converts the local seed; recovered Raft log or Snapshot supersedes it.
         */
        public Membership bootstrap() {
            Set<Member> members = new java.util.HashSet<>();
            membership.voters().forEach(id -> members.add(new Member(id, MembershipRole.VOTER)));
            membership.learners().forEach(id -> members.add(new Member(id, MembershipRole.LEARNER)));
            return Membership.stable(configurationLogIndex, members);
        }
    }
}
