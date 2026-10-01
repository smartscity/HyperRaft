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
