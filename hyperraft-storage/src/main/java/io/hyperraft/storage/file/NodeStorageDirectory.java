package io.hyperraft.storage.file;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Objects;

/**
 * Filesystem namespace for one local Node and its Group replicas.
 *
 * <p>Identities are encoded before they become path components. The Node
 * directory also owns node-local durable catalogs outside any Group log.
 */
public record NodeStorageDirectory(Path path) {
    public static NodeStorageDirectory at(Path root, NodeId node) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(node, "nodeId");
        return new NodeStorageDirectory(root.toAbsolutePath().normalize()
                .resolve(encode(node.value())));
    }

    public ReplicaStorageDirectory replica(GroupId group) {
        Objects.requireNonNull(group, "groupId");
        return new ReplicaStorageDirectory(path.resolve(encode(group.value())));
    }

    public AtomicStorageFile file(String name) {
        return new AtomicStorageFile(path.resolve(name));
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
