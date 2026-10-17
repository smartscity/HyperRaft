# Identity

Each public record below is defined in its own file under `io.hyperraft.core.identity`.

```java
import java.util.Objects;

public record ClusterId(String value) {
    public ClusterId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank() || value.equals("0")) throw new IllegalArgumentException("clusterId");
    }
}

public record NodeId(String value) {
    public NodeId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank() || value.equals("0")) throw new IllegalArgumentException("nodeId");
    }
}

public record GroupId(String value) {
    public GroupId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank() || value.equals("0")) throw new IllegalArgumentException("groupId");
    }
}

public record SnapshotId(String value) {}
```

All identity types are immutable and strongly typed. The three topology identities use stable, non-blank, case-sensitive strings. Their constructors reject `null`, blank values, and the exact value `"0"` (reserved invalid); they do not trim, change case, or parse numbers. Java record equality and hash code compare the exact string value. When ordering is required, use `String.compareTo` (locale-independent UTF-16 code-unit order). Protocol and persistence codecs encode the same UTF-8 value with an explicit length; they must not convert IDs through `long`, UUID, a platform-default charset, or a display label. The physical wire format remains defined by the protocol codec decision.

`ClusterId.value()` can be `PROD-HK-03`, `NodeId.value()` can be `node-1`, and `GroupId.value()` can be `group-account`. Numeric-looking strings such as `"1001"` are also valid IDs, but remain strings. Once assigned, an ID is never reused for another Cluster, Node, or Group.
