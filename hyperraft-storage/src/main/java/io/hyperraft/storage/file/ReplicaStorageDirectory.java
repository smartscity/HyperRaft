package io.hyperraft.storage.file;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;

import java.nio.file.Path;

/**
 * Filesystem namespace for one local replica; identities never become raw path
 * components.
 */
public record ReplicaStorageDirectory(Path path) {
    public static ReplicaStorageDirectory at(Path root, NodeId node, GroupId group) {
        return NodeStorageDirectory.at(root, node).replica(group);
    }

    public AtomicStorageFile file(String name) {
        return new AtomicStorageFile(path.resolve(name));
    }

}
