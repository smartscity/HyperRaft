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
