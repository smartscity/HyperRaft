package io.hyperraft.storage.file;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.Member;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.MembershipRole;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.FileVisitResult;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.StandardOpenOption;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.CRC32C;

/**
 * Durable node-local authorization to host Group replicas.
 *
 * <p>This catalog is only a local lifecycle record. Raft log and Snapshot
 * membership always supersede its bootstrap seed. A durable tombstone prevents
 * a removed Group from reappearing from stale server configuration on restart.
 * Replacement is atomic and forced through {@link AtomicStorageFile}.
 */
public final class FileReplicaHostingCatalog {
    private static final int MAGIC = 0x48524843;
    private static final int VERSION = 1;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_GROUPS = 16_384;
    private static final int MAX_TEXT_BYTES = 512;

    private final AtomicStorageFile file;
    private final NodeId local;
    private final NodeStorageDirectory directory;
    private Map<GroupId, Entry> entries;

    public FileReplicaHostingCatalog(Path root, NodeId local) {
        this.local = Objects.requireNonNull(local, "local");
        directory = NodeStorageDirectory.at(root, local);
        file = directory.file("replica-hosting.data");
        entries = file.exists() ? decode(file.read(MAX_BYTES)) : null;
    }

    /**
     * Seeds legacy configured Groups once, before any Replica is assembled.
     *
     * <p>After the catalog exists, it is the local hosting authority and
     * configured bootstrap Groups cannot resurrect durable tombstones.
     */
    public synchronized Map<GroupId, HostingSeed> initialize(
            Map<GroupId, Membership> configured) {
        return initialize(configured, Set.of());
    }

    /**
     * Seeds first-creation Groups with their business StateMachine requirement.
     */
    public synchronized Map<GroupId, HostingSeed> initialize(
            Map<GroupId, Membership> configured, Set<GroupId> typedGroups) {
        Objects.requireNonNull(configured, "configured");
        Objects.requireNonNull(typedGroups, "typedGroups");
        if (!configured.keySet().containsAll(typedGroups)) {
            throw new IllegalArgumentException("typed Group outside initial configuration");
        }
        if (entries == null) {
            Map<GroupId, Entry> initial = new HashMap<>();
            configured.forEach((group, membership) -> {
                Objects.requireNonNull(group, "groupId");
                Objects.requireNonNull(membership, "membership");
                if (!membership.contains(local)) {
                    throw new IllegalArgumentException("configured Group does not host local Node");
                }
                initial.put(group,
                        new Entry(true, typedGroups.contains(group),
                                new HostingSeed(new GroupMembershipConfig(
                                membership.asGroupMembership().configuration().voters(),
                                membership.asGroupMembership().configuration().learners()),
                                membership.configurationLogIndex())));
            });
            publish(initial);
        }
        return hosted();
    }

    /**
     * Returns active local hosting seeds, not an effective Membership view.
     */
    public synchronized Map<GroupId, HostingSeed> hosted() {
        if (entries == null) {
            throw new IllegalStateException("hosting catalog not initialized");
        }
        Map<GroupId, HostingSeed> active = new LinkedHashMap<>();
        entries.forEach((group, entry) -> {
            if (entry.active()) {
                active.put(group, entry.seed());
            }
        });
        return Map.copyOf(active);
    }

    /**
     * Durably authorizes a new local Learner before constructing its Replica.
     *
     * <p>Repeated calls for an active Group keep its original seed; callers
     * must derive subsequent truth from its recovered Raft state.
     */
    public synchronized boolean ensure(GroupId groupId, GroupMembershipConfig seed) {
        return ensure(groupId, seed, false);
    }

    /**
     * Persists the business StateMachine requirement with the hosting seed.
     */
    public synchronized boolean ensure(GroupId groupId, GroupMembershipConfig seed,
                                       boolean typed) {
        requireInitialized();
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(seed, "seed");
        if (!seed.learners().contains(local) || seed.voters().contains(local)) {
            throw new IllegalArgumentException("new local Replica must start as Learner");
        }
        Entry existing = entries.get(groupId);
        if (existing != null && existing.active()) {
            return false;
        }
        if (existing != null) {
            purgeRemoved(groupId);
        }
        Map<GroupId, Entry> next = new HashMap<>(entries);
        next.put(groupId, new Entry(true, typed, new HostingSeed(seed, 0)));
        publish(next);
        return true;
    }

    /**
     * Durably withdraws local hosting after actual stable Membership removal.
     *
     * <p>The caller stops the Replica and cleans old Group storage only after
     * this tombstone is forced. A crash cannot restore it from old config.
     */
    public synchronized boolean tombstone(GroupId groupId) {
        requireInitialized();
        Entry existing = entries.get(groupId);
        if (existing == null || !existing.active()) {
            return false;
        }
        Map<GroupId, Entry> next = new HashMap<>(entries);
        next.put(groupId, new Entry(false, existing.typed(), existing.seed()));
        publish(next);
        return true;
    }

    public synchronized boolean removed(GroupId groupId) {
        requireInitialized();
        Entry entry = entries.get(groupId);
        return entry != null && !entry.active();
    }

    /**
     * Returns whether one active Group requires a business StateMachine.
     */
    public synchronized boolean typed(GroupId groupId) {
        requireInitialized();
        Entry entry = entries.get(groupId);
        if (entry == null || !entry.active()) {
            throw new IllegalArgumentException("Group is not locally hosted");
        }
        return entry.typed();
    }

    /**
     * Deletes stale Group data only while a durable tombstone prevents restart.
     *
     * <p>The Server must stop and withdraw the Replica before calling this.
     * An interrupted purge can be retried because the tombstone remains.
     */
    public synchronized void purgeRemoved(GroupId groupId) {
        requireInitialized();
        if (!removed(groupId)) {
            throw new IllegalStateException("Group is not durably tombstoned");
        }
        Path group = directory.replica(groupId).path();
        if (!Files.exists(group)) {
            return;
        }
        try {
            Files.walkFileTree(group, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes)
                        throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path path, IOException failure)
                        throws IOException {
                    if (failure != null) {
                        throw failure;
                    }
                    Files.delete(path);
                    return FileVisitResult.CONTINUE;
                }
            });
            try (FileChannel node = FileChannel.open(directory.path(), StandardOpenOption.READ)) {
                node.force(true);
            }
        } catch (IOException failure) {
            throw new StorageIoFailure("unable to purge removed Replica " + groupId, failure);
        }
    }

    private void requireInitialized() {
        if (entries == null) {
            throw new IllegalStateException("hosting catalog not initialized");
        }
    }

    private void publish(Map<GroupId, Entry> next) {
        file.replace(encode(next));
        entries = Map.copyOf(next);
    }

    private byte[] encode(Map<GroupId, Entry> source) {
        if (source.size() > MAX_GROUPS) {
            throw new IllegalArgumentException("too many hosted Group records");
        }
        TreeMap<String, Entry> ordered = new TreeMap<>();
        source.forEach((group, entry) -> ordered.put(group.value(), entry));
        int size = 12 + 4;
        for (var item : ordered.entrySet()) {
            size = Math.addExact(size, textSize(item.getKey()) + 2 + 8 + 8);
            for (NodeId node : item.getValue().seed().membership().voters()) {
                size = Math.addExact(size, textSize(node.value()));
            }
            for (NodeId node : item.getValue().seed().membership().learners()) {
                size = Math.addExact(size, textSize(node.value()));
            }
        }
        if (size > MAX_BYTES) {
            throw new IllegalArgumentException("hosting catalog size limit exceeded");
        }
        ByteBuffer bytes = ByteBuffer.allocate(size);
        bytes.putInt(MAGIC).putInt(VERSION).putInt(ordered.size());
        for (var item : ordered.entrySet()) {
            putText(bytes, item.getKey());
            Entry entry = item.getValue();
            bytes.put((byte) (entry.active() ? 1 : 0));
            bytes.put((byte) (entry.typed() ? 1 : 0));
            bytes.putLong(entry.seed().configurationLogIndex());
            putNodes(bytes, entry.seed().membership().voters());
            putNodes(bytes, entry.seed().membership().learners());
        }
        CRC32C checksum = new CRC32C();
        checksum.update(bytes.array(), 0, bytes.position());
        bytes.putInt((int) checksum.getValue());
        return bytes.array();
    }

    private Map<GroupId, Entry> decode(byte[] image) {
        if (image.length < 16 || image.length > MAX_BYTES) {
            throw new IllegalStateException("hosting catalog length invalid");
        }
        CRC32C checksum = new CRC32C();
        checksum.update(image, 0, image.length - 4);
        ByteBuffer bytes = ByteBuffer.wrap(image);
        if (bytes.getInt() != MAGIC || bytes.getInt() != VERSION) {
            throw new IllegalStateException("hosting catalog header invalid");
        }
        int count = bytes.getInt();
        if (count < 0 || count > MAX_GROUPS
                || (int) checksum.getValue() != ByteBuffer.wrap(image, image.length - 4, 4)
                        .getInt()) {
            throw new IllegalStateException("hosting catalog count or checksum invalid");
        }
        Map<GroupId, Entry> recovered = new HashMap<>();
        try {
            for (int index = 0; index < count; index++) {
                GroupId group = new GroupId(readText(bytes));
                int active = Byte.toUnsignedInt(bytes.get());
                int typed = Byte.toUnsignedInt(bytes.get());
                if (active > 1 || typed > 1) {
                    throw new IllegalStateException("hosting catalog state invalid");
                }
                long seedIndex = bytes.getLong();
                GroupMembershipConfig seed = new GroupMembershipConfig(
                        readNodes(bytes), readNodes(bytes));
                if (!seed.participants().contains(local)
                        || recovered.put(group,
                                new Entry(active == 1, typed == 1,
                                        new HostingSeed(seed, seedIndex))) != null) {
                    throw new IllegalStateException("hosting catalog record invalid");
                }
            }
        } catch (RuntimeException failure) {
            throw new IllegalStateException("hosting catalog corrupt", failure);
        }
        if (bytes.position() != image.length - 4) {
            throw new IllegalStateException("hosting catalog trailing bytes");
        }
        return Map.copyOf(recovered);
    }

    private static int textSize(String text) {
        int length = text.getBytes(StandardCharsets.UTF_8).length;
        if (length < 1 || length > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("hosting catalog identity length invalid");
        }
        return 4 + length;
    }

    private static void putText(ByteBuffer bytes, String text) {
        byte[] encoded = text.getBytes(StandardCharsets.UTF_8);
        textSize(text);
        bytes.putInt(encoded.length).put(encoded);
    }

    private static String readText(ByteBuffer bytes) {
        int length = bytes.getInt();
        if (length < 1 || length > MAX_TEXT_BYTES || length > bytes.remaining()) {
            throw new IllegalStateException("hosting catalog identity invalid");
        }
        byte[] encoded = new byte[length];
        bytes.get(encoded);
        return new String(encoded, StandardCharsets.UTF_8);
    }

    private static void putNodes(ByteBuffer bytes, Set<NodeId> nodes) {
        bytes.putInt(nodes.size());
        nodes.stream().map(NodeId::value).sorted().forEach(node -> putText(bytes, node));
    }

    private static Set<NodeId> readNodes(ByteBuffer bytes) {
        int count = bytes.getInt();
        if (count < 0 || count > MAX_GROUPS) {
            throw new IllegalStateException("hosting catalog Node count invalid");
        }
        java.util.HashSet<NodeId> nodes = new java.util.HashSet<>();
        for (int index = 0; index < count; index++) {
            if (!nodes.add(new NodeId(readText(bytes)))) {
                throw new IllegalStateException("duplicate hosting catalog Node");
            }
        }
        return Set.copyOf(nodes);
    }

    /**
     * Bootstrap-only local seed retained for recovery of the Group's own log.
     */
    public record HostingSeed(GroupMembershipConfig membership,
                              long configurationLogIndex) {
        public HostingSeed {
            Objects.requireNonNull(membership, "membership");
            if (configurationLogIndex < 0) {
                throw new IllegalArgumentException("configurationLogIndex");
            }
        }

        /**
         * Converts the local recovery seed into the legacy bootstrap value.
         *
         * <p>The recovered log or Snapshot may replace this seed before the
         * Replica starts serving protocol traffic.
         */
        public Membership bootstrap() {
            java.util.HashSet<Member> members = new java.util.HashSet<>();
            membership.voters().forEach(id ->
                    members.add(new Member(id, MembershipRole.VOTER)));
            membership.learners().forEach(id ->
                    members.add(new Member(id, MembershipRole.LEARNER)));
            return Membership.stable(configurationLogIndex, members);
        }
    }

    private record Entry(boolean active, boolean typed, HostingSeed seed) {}
}
