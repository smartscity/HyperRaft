# Binary

```java
public final class BinaryReader {
    public int readInt(byte[] source, int offset);
    public long readLong(byte[] source, int offset);
    public short readShort(byte[] source, int offset);
}

public final class BinaryWriter {
    public void writeInt(byte[] target, int offset, int value);
    public void writeLong(byte[] target, int offset, long value);
    public void writeShort(byte[] target, int offset, short value);
}

public enum ByteOrder {
    BIG_ENDIAN,
    LITTLE_ENDIAN
}
```

## Current framing implementation

The current MVP codecs share stateless `BinaryReader` / `BinaryWriter` operations for
big-endian ByteBuffer allocation/wrapping, bounded length-prefixed bytes and UTF-8,
canonical booleans, and trailing-byte validation. DataInputStream/DataOutputStream
variants serve in-memory application payloads. Schema order, null representation,
version tags, checksums, identity validation, and field limits stay with the owning codec.
