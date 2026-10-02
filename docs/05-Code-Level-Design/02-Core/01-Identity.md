# Identity

```java
public record ClusterId(String value) {}
public record NodeId(long value) {}
public record GroupId(long value) {}
public record SnapshotId(String value) {}
```

All identity types are immutable and strongly typed.

`ClusterId.value()` is a stable, non-blank Cluster identifier such as `PROD-HK-03`; it is not a mutable display name. `GroupId` remains a stable 64-bit value.
