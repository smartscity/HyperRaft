# Bytes

**Purpose and usage.** A bounded, read-only view of a payload region. **Package:** `api.data`; **module:** `hyperraft-api` (JDK only). Command codecs provide it; Core reads only length and logical metadata. Runtime owns the underlying lease; Codec/Transport/Storage may use their physical adapter's bulk operations. See [LogEntry](../consensus/11-LogEntry.md), [queue/buffer ownership](../../14-Code-Level-Design/10-Queue-Buffer-Ownership.md), and [performance](../../../docs/11-Performance.md).

```java
public interface Bytes {
    int length();
    void copyTo(int sourceOffset, byte[] destination, int destinationOffset, int length);
}
```

`copyTo` is a bounded interoperability path, not the required hot-path transfer. The standard physical adapter is `codec.data.DirectBufferBytes`, backed by Agrona `DirectBuffer`; its package-local bulk access is used by the Codec. The same preallocated view object can be rebound only after its prior lease and all consumers finish. Neither the public interface nor Core exposes `wrap`, a mutable array, a `ByteBuffer`, an address, or a write method.

A borrowed Bytes reference is valid only for the documented lease/generation. During that period both the bound region **and its contents** are stable. A ring slot may be reused independently of its payload lease. Long-lived Log metadata keeps index/term/kind and an owned handle or reload position, not a dangling Bytes view. The owner accounts for close, timeout, cancellation, late completion and multiple consumers before reuse. Conversion between Bytes and the standard DirectBuffer adapter does not clone the payload; necessary receive/reassembly/WAL/publication copies are listed in [the boundary copy budget](../../14-Code-Level-Design/10-Queue-Buffer-Ownership.md).
