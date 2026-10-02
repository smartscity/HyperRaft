package io.hyperraft.storage.election;

public interface ElectionMetadataStorage {
    ElectionMetadata load();

    void save(ElectionMetadata metadata);
}
