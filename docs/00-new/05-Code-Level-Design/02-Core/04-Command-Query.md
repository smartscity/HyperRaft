# Command / Query

```java
public interface Command {
}

public record WriteResult(
        long logIndex,
        long term
) {}

// io.hyperraft.core.query
public interface Query<R> {
}

public enum ReadConsistency {
    LINEARIZABLE,
    FOLLOWER
}
```

`Command` and `Query` are transport-independent application contracts.

`WriteResult` is the shared write result used by Runtime, Client, and `Response<WriteResult>`.

`ReadConsistency` is the shared Core query policy used by Client and Runtime.
