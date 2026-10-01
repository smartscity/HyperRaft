# Command / Query

```java
public interface Command {
}

public record WriteResult(
        long logIndex,
        long term
) {}

public interface Query<R> {
}
```

`Command` and `Query` are transport-independent application contracts.

`WriteResult` is the shared write result used by Runtime, Client, and `Response<WriteResult>`.