# Replication encoding with bounded payload copies

## Scope and audit before implementation

Baseline `ff2bc94`. The [previous isolated comparison](../benchmark/analysis/2026-12-15-write-ablation/final-report.en.md#gaps-against-the-matched-controls)
showed fewer allocated bytes per transfer with
[peer fan-out reuse](Peer-Fanout-2026-12-14.md) in both histories at 64
outstanding. The new question is whether fewer temporary copies during
each remaining encoding improve allocations, CPU and end-to-end latency.
The previous encoder requested a defensive copy of every entry payload
during sizing and another while writing the replication body.

A structural screen covered 691 tracked production Java sources. No
screened infrastructure imports appeared in Core or Consensus.
LeaderReplicationFlow already has 458 lines. The peer adapter owns
encoder selection, independently of its choice to reuse an encoded body.

| Priority and categories | Risk and scope |
| --- | --- |
| P0 B G K M | Retain defensive input, immutable entries, independent envelopes, request IDs, per-peer rejection, durable acknowledgements and quorum. Write only to the encoder's current private byte array. No retained buffer or cross-thread transfer. |
| P1 A D E N O | Keep one replication layout and separate how entry bytes are copied. Do not add a queue, cache, lifecycle or mode branch to the protocol. |
| P1 C F H L | A bounded payload copy is an operation on LogEntry. It takes only an array and offset. Keep transport and ByteBuffer out of Core. Validate every size before body allocation. |
| P2 I J P | No metrics or log payload diagnostics in consensus. Compare the opt-in, the existing encoder and an independent fixed-format reference in tests. |

## Pattern opportunities

| Problem | Candidate pattern | Decision |
| --- | --- | --- |
| Payload access | Strategy and factory method | Select the stateless copying strategy once at channel construction. Keep a single codec path for sizes, bounds, fields and version. |
| Ownership | Value Object and Adapter | The existing immutable entry performs the copy. The codec owns the output array. No payload, view or reference to the backing storage is returned. |
| Multiple peers | Decorator | Keep the existing call-local fan-out sender. The same selected encoder serves direct sends, cache misses and retries. |
| Dispatch and lifecycle | Command and Observer | Keep existing envelope submission and per-peer completion. An additional State, Composite, handler chain or timing layer has no new role. |
| Assembly | Builder and Abstract Factory | No new graph, public configuration object or family of adapters. The existing channel and codec are the assembly and wire boundaries. |

## Decision and validation

`hyperraft.experimental.compactEncoding` defaults to false. The existing
`RaftPeerCodec.encode(Replication)` remains the direct reference behavior.
An additive encoder factory selects the same behavior or the bounded
copy strategy for one Replica channel. `LogEntry.copyPayloadTo(byte[], int)`
is additive. The record constructor and `payload()` keep their defensive
copies. No callback is given access to the entry's array.

A compact write uses the validated payload length and copies the entry
into the final body once. With a 32-entry batch of 29-byte commands this
removes 64 temporary arrays and 1,856 payload bytes of copying per
encoding in the source algorithm. The final wire array, envelope copies
and decoding still exist. JVM allocation, peer reuse and batching affect
measured savings.

Check empty heartbeats, mixed kinds, large and boundary-sized entries,
the total payload limit, defensive ownership and malformed frames. Verify
old and new selections against identical bytes and the existing v2/v3
decoder. Keep [peer framing](../05-Code-Level-Design/06-Transport/03-Message-Codec-Handler.md),
[replication ordering](../06-Core-Flows/06-Log-Replication-And-Durability-Flow.md)
and the [peer SPI](../05-Code-Level-Design/06-Transport/01-SPI.md) unchanged.

## Architecture and design pattern review

* `LogEntry` remains an immutable Value Object. Its additive copy
  operation uses a checked primitive array copy with no callback,
  ByteBuffer, infrastructure or policy import. It adds no fields.
* `RaftPeerCodec` retains the single v3 body layout. A private Strategy
  changes only sizing and payload emission. Both paths use the same
  kind validation and size limits. The decoder, v2 compatibility and
  envelope are untouched. The direct path writes to the array of the
  exact-size heap buffer allocated by the binary writer.
* `ReplicaPeerChannel` adds one final encoder reference and no mutable
  fields. It selects once and supplies the same encoder to the existing
  two-slot sender. Protocol handlers, retries and request IDs keep their
  original owners. There is no new lifecycle, executor, protocol branch,
  pooled storage, Builder or handler chain.
* `CompactReplicationEncodingTest` checks a fixed v3 byte sequence,
  both length limits, v2 compatibility, kind and length errors, truncation
  and ownership. `ReplicationFanoutTest` checks direct and shared offers
  with independent envelope IDs and unchanged payloads.

## Reproducing the allocation check

Run from the repository root with the JDK 21 benchmark distribution
already built. The [source](../benchmark/evidence/2026-12-15-encoding/EncodingAllocation.java)
counts current-thread Java heap allocation without timers. It constructs
one immutable batch per payload length and warms each selected encoder
with 32 calls. It then verifies every measured result byte for byte
against the reference. The two allocation columns are totals over
128 body encodings per strategy. Runtime compilation and object alignment
can vary between JVMs.

```sh
lib=hyperraft-benchmark/build/install/hyperraft-benchmark/lib
"$JAVA_HOME/bin/java" --class-path "$lib/*" docs/benchmark/evidence/2026-12-15-encoding/EncodingAllocation.java
```

The [local check and artifact hashes](../benchmark/evidence/2026-12-15-encoding/result.txt)
come from one run on Homebrew OpenJDK 21.0.12.1. Both reference bodies
decoded to the original requests. Every measured encoding matched its
reference byte for byte.

| Entries × payload bytes | Wire body bytes | Reference heap bytes per body | Compact heap bytes per body | Reduction |
| --- | ---: | ---: | ---: | ---: |
| 32 × 29 | 1,647 | 4,880 | 1,808 | 62.95% |
| 32 × 1,024 | 33,487 | 100,208 | 33,648 | 66.42% |

These counts cover synchronous body encoding only. They exclude peer
reuse, transport, receive-side decoding and persistence. They establish
no end-to-end latency, CPU or throughput advantage.
