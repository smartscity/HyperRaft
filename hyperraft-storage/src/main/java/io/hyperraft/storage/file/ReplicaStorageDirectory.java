package io.hyperraft.storage.file;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Objects;

/**
 * Filesystem namespace for one local replica; identities never become raw path
 * components.
 */
public record ReplicaStorageDirectory(Path path) {
    public static ReplicaStorageDirectory at(Path root, NodeId node, GroupId group) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(node, "nodeId");
        Objects.requireNonNull(group, "groupId");
        return new ReplicaStorageDirectory(
                root.toAbsolutePath()
                        .normalize()
                        .resolve(encode(node.value()))
                        .resolve(encode(group.value())));
    }

    public AtomicStorageFile file(String name) {
        return new AtomicStorageFile(path.resolve(name));
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
