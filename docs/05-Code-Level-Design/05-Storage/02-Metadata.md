# Metadata

```java
public record RaftMetadata(
        long currentTerm,
        NodeId votedFor
) {}

public interface MetadataStorage {
    RaftMetadata load(GroupId groupId);
    void save(GroupId groupId, RaftMetadata metadata);
    void sync();
}
```

## Current file adapter

`ElectionMetadataCodec` owns the V1 header, vote byte bound, file size, and CRC32
trailer. `FileElectionMetadataStorage` reads using the codec-owned maximum and
performs durable replacement. Generic big-endian allocation and length-prefixed
writing use Tools; persistent schema and corruption outcomes stay in Storage.

Current startup reads `ElectionMetadata(currentTerm, votedFor)` before protocol
admission. The atomic replacement is forced before a new term or granted vote
can be made visible to peers. Recovery rejects corrupt metadata and rejects a
term lower than the persisted log's last term.
