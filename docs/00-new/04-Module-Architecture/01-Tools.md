# 04.01 hyperraft-tools

## Responsibility

Reusable, stateless, non-domain utility capabilities.

## Initial Structure

```text
binary
compression
checksum
time
number
collection
validation
```

Compression belongs here as a package, not a standalone Gradle module.

Initial compression types:

```text
NONE
LZ4
```

Future:

```text
GZIP
ZSTD
SNAPPY
```

## Boundary

Allowed:

```text
BinaryReader
BinaryWriter
Bits
Endian
Checksums
Time helpers
Number helpers
Compression primitives
Collection helpers
```

Forbidden:

```text
RaftUtils
GroupUtils
MembershipUtils
SnapshotUtils
SinkUtils
```
