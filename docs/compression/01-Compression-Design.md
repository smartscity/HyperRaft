# HyperRaft Compression Design

This document is the Source of Truth for compression capability and algorithm policy.

## Goals

- reduce bandwidth/storage where beneficial;
- preserve low-latency Hot Path behavior;
- allow algorithm evolution without changing domain semantics.

## Algorithms

| Algorithm | Status | Intended Use |
|---|---|---|
| `NONE` | Required | default/no compression |
| `LZ4` | Initial implementation | wire, Snapshot, archive where enabled |
| `GZIP` | Reserved | future cold Snapshot/archive compatibility |

The SPI must allow additional algorithms without changing Raft Core.

## Compression SPI

Conceptually:

```text
CompressionCodec
├── type
├── maxCompressedLength
├── compress
└── decompress
```

Exact Java signatures are frozen in Class Design before implementation.

## Policy

Compression is selected by data path and configuration, not by Raft domain objects.

Wire compression uses a size threshold and must be independently configurable from Snapshot/archive compression.

## Physical Metadata

Compressed physical records must carry enough codec/version information for deterministic decode. Exact wire/storage fields belong to Codec/Data Structure design.

## Thread Ownership

See `../08-thread-model/10-Compression-Threading.md`.

No generic CompressionAgent exists in the initial runtime.
