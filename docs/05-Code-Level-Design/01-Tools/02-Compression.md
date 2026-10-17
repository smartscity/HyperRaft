# Compression — future-only sketch

There is no `io.hyperraft.tools.compression` package or compression SPI in
the current implementation. Wire and storage formats must remain unchanged during
architecture cleanup. Introducing compression requires a separate versioned
format design and compatibility review; no `Compressor`,
`CompressionType`, or LZ4 adapter is implied by this document.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# Compression

```java
public interface Compressor {
    CompressionType type();
    int compress(byte[] source, int sourceOffset, int sourceLength,
                 byte[] target, int targetOffset);
    int decompress(byte[] source, int sourceOffset, int sourceLength,
                   byte[] target, int targetOffset);
}

public enum CompressionType {
    NONE,
    LZ4
}

public final class NoopCompressor implements Compressor {}
public final class Lz4Compressor implements Compressor {}
```

</details>
