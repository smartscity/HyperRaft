# Command / Query

```java
public interface Command<R> {
}

// io.hyperraft.core.query
public interface Query<R> {
}

public enum ReadConsistency {
    LINEARIZABLE,
    LOCAL
}
```

`Command` and `Query` are transport-independent application contracts.

`Command` and `Query<R>` are markers. One application `CommandCodec` handles write payloads, and one application `QueryCodec` handles query and result payloads. The Client encodes a request once; the State stripe decodes immediately before the business callback. Default record encoding and optional application codecs are the active paths. The broader `PayloadCodec<T>` registration design remains deferred.

The default Command payload is version 1: one version byte, a length-prefixed UTF-8 record class name, then components in canonical record order. Primitive values use big-endian binary; `String`, `byte[]`, and enum names use length-prefixed bytes with `-1` for null. The default format supports only the field types listed in the Typed Write MVP phase plan and is not a frozen cross-version schema. Metadata for each record class is cached. A custom `CommandCodec` replaces this entire payload encoding.

`Command<R>` binds the direct business result type. `WriteResult` is no longer the Client execute result; log index and term remain framework metadata. A business rejection returned as R is a successful framework apply.

`ReadConsistency` is the shared Core query policy used by Client and Runtime.

One CommandCodec also encodes/decodes the typed write result. No additional application-result envelope is introduced. Existing void applications migrate to Command<Void> and return null.
