# Snapshot Storage

```java
public interface SnapshotStorage {

    void save(
            Snapshot snapshot,
            byte[] data);

    Optional<Snapshot> latest(
            GroupId groupId);

    byte[] load(
            SnapshotId snapshotId);

    void delete(
            SnapshotId snapshotId);
}
```

`Snapshot` 使用 `hyperraft-core` 中的领域对象。

如果以后出现存储层专属信息，再单独增加存储元数据类型。