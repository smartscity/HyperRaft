package io.hyperraft.storage.election;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.ReplicaStorageDirectory;

import java.nio.file.Path;

/** Election metadata adapter; completion follows the durable file replacement boundary. */
public final class FileElectionMetadataStorage implements ElectionMetadataStorage {
    private static final int MAX_FILE_BYTES = 24 + 1024;
    private final AtomicStorageFile file;
    private final ElectionMetadataCodec codec = new ElectionMetadataCodec();

    public FileElectionMetadataStorage(Path root, NodeId nodeId, GroupId groupId) {
        file = ReplicaStorageDirectory.at(root, nodeId, groupId).file("election.metadata");
    }

    @Override
    public ElectionMetadata load() {
        return file.exists()
                ? codec.decode(file.read(MAX_FILE_BYTES))
                : new ElectionMetadata(0, null);
    }

    @Override
    public synchronized void save(ElectionMetadata metadata) {
        file.replace(codec.encode(metadata));
    }
}
