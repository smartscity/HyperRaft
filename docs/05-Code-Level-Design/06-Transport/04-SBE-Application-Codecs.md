# SBE application codecs

## Scope and selection

`SbeCodecs.builder().command(request, result).query(request, result).build()`
assembles optional implementations exposed by `commands()` and `queries()`.
They remain available for explicit injection. Normal startup selection uses
`CodecFormat` and `ApplicationCodecs`; SBE loads application-owned mappings through
`SbeSchemaProvider`. The [configuration contract](../../03-Configuration/12-Application-Codec.md)
owns property names, defaults and override rules. Preserve
the default record codecs, Aeron and outer Peer/RPC wire versions. No live
switching or default change is involved. Benchmark execution remains excluded.

## Ownership and contracts

`SbeMessageCodec<T>` adapts a Java value to generated SBE accessors. It declares
its Java type, immutable `SbeMessageType` and exact body length, writes one body,
and returns `SbeDecoded<T>` containing the value and body bytes consumed.
Adapters must be thread-safe, deterministic, bounded and nonblocking. They
validate variable lengths before allocation and never retain supplied buffers.
Mutable generated accessors belong to each invocation. Body offsets are zero.

`SbeMessageType` owns schema ID, template ID, version and fixed block length.
All are unsigned 16-bit values below the SBE null sentinel 65535. The framework
supplies the standard eight-byte little-endian header in the order blockLength,
templateId, schemaId, version. Application schemas must use this header layout
and little-endian bodies; custom headers are not supported.

`SbeBindings` owns immutable request/result associations. The builder accepts at
most 1024 request bindings in total. Duplicate request classes or message
identities (schema ID plus template ID) fail construction. One exact adapter
instance may be reused for a shared result. Command and Query request types must
implement their respective Core contracts. Results are selected from the request
binding, including null results, never guessed from the returned object's type.
Null requests fail; result adapters explicitly define null representation.

`SbePayload` owns framing, byte bounds and adapter calls. It allocates exact,
bounded body storage per encode and returns an independent encoded array. It
presents a bounded body view when decoding and validates type, schema, exact
version, exact block length and full consumption. First delivery supports the
registered version exactly; other versions and record payloads fail explicitly.
Command/Query and result limits reuse existing RPC limits. Typed
`SbeCodecException.Reason` distinguishes unsupported type, schema mismatch,
malformed payload, size, value type and adapter failures.

## Compatible caller-target command encoding (2026-11-14)

SBE command strategies additionally implement `TargetCommandCodec`: exact request
and result lengths plus writes into a caller-owned ByteBuffer. Original
CommandCodec byte-array methods and selection remain available. The target path
uses identical SBE header/body bytes, checks size and writable capacity before
mutation, advances exactly the encoded length and preserves byte order. Body
views and generated flyweights are invocation-local; adapters cannot retain them.
An adapter failure may change destination bytes but does not advance the caller
position or publish success. No retained scratch, pool or worker is introduced.

The normal-account Benchmark supplies generated schema 4201/v1, shared by both
engines through explicit `benchmark.accountCodec=LEGACY|SBE` selection. LEGACY
remains the default primary control. SBE Request/Result comparisons use separate
directories and reports; old payloads and unsupported precomputed commands fail
explicitly. Schema SHA-256 and actual encoded sizes are comparison metadata.
This does not migrate stored commands or change Raft wire/disk formats.

## Lifecycle and patterns

Reuse Strategy through existing Codec interfaces, Adapter for generated code,
and Builder for validated immutable assembly. Buffers and flyweights belong to
individual calls. There is no queue, scratch cache, worker, Group-local resource
or close operation. Core and Runtime acquire no new state. ServiceLoader discovers
application mappings during startup only; each assembly publishes its own immutable
registry. No State hierarchy is needed because live switching is not provided.
Invalid input must not poison later calls. Shutdown, timeout and
overload retain their existing RPC owners.

## Compatibility and acceptance

Command payloads enter the Raft log. Acceptance uses new isolated data directories
and replays each codec's own data after restart. Migrating existing logs requires
a separate explicit format discriminator and migration design. SBE version
evolution and backward readers must be supplied explicitly; there is no
exception-driven fallback or automatic cross-format compatibility.

Acceptance covers generated business adapters, all request/result paths, byte
ownership, malformed/truncated/oversize data, identity/version/type mismatches,
registration bounds, concurrent calls and real three-node Aeron reads, writes,
failover and restart using both codecs. Generate fixtures during the build.
Performance comparison remains future work under the
[selection rationale](../../engineering/Codec-Alternatives-and-SBE-Design.md).

## Application integration

The runnable [account schema](../../../hyperraft-transport/src/testFixtures/sbe/account.xml)
and [adapter example](../../../hyperraft-transport/src/testFixtures/java/io/hyperraft/transport/codec/sbe/example/AccountSbeCodecs.java)
live in test fixtures, not in the production business model. Applications keep
their own schemas and generated code. `SbeMessageType` metadata should come from
the generated encoder constants; the generator runs at build time, not startup.
The Gradle generation task in [Transport](../../../hyperraft-transport/build.gradle.kts)
is a working example. Pin generator/runtime dependencies in the application.

Package application-supplied mappings in a public `SbeSchemaProvider` with a public
no-argument constructor. Its `register(SbeCodecs.Builder)` method adds bindings;
place its fully qualified class name in
`META-INF/services/io.hyperraft.transport.codec.sbe.SbeSchemaProvider`.
The executable [provider](../../../hyperraft-transport/src/testFixtures/java/io/hyperraft/transport/codec/sbe/example/AccountSbeSchemaProvider.java)
and fixture service descriptor demonstrate the same path used by production.
The framework discovers mappings only when configured for SBE. It validates
registered mappings, but cannot infer whether every possible business operation
was registered; unregistered operations still fail when used.

```java
var client = HyperRaftClient.builder()
        .clusterId(clusterId)
        .discovery(discovery)
        .transport(aeronConfig)
        .codec(CodecFormat.SBE)
        .build();

var server = HyperRaftServer.createTyped(
        serverConfig.withCodec(CodecFormat.SBE), stateMachineFactory);
```

Alternatively, existing explicit injection remains supported with default RECORD
configuration. With application-supplied `creditMapping`, `balanceMapping` and
`receiptMapping`, assemble and inject the existing contracts:

```java
var codecs = SbeCodecs.builder()
        .command(creditMapping, receiptMapping)
        .query(balanceMapping, receiptMapping)
        .build();

var client = HyperRaftClient.builder()
        .clusterId(clusterId)
        .discovery(discovery)
        .transport(aeronConfig)
        .commandCodec(codecs.commands())
        .queryCodec(codecs.queries())
        .build();

var server = HyperRaftServer.createTyped(
        serverConfig, stateMachines, codecs.commands(), codecs.queries(),
        TypedWriteSettings.defaults(), ReadSettings.defaults());
```

Client and Server each assemble compatible mappings in their own process. Use the
same result adapter instance for requests sharing a schema/template identity in
one assembly. All result encoding is SBE; none inherits the record-result default.
Empty explicitly built registries are valid and reject all unregistered operations;
configuration-driven SBE discovery rejects an empty registry at startup. Validation
failure never registers a type dynamically. The default Client builder and
default Server factories continue to choose the record codecs.

## Earlier verified implementation snapshot (explicit injection)

Verified on 2026-10-17 against base commit `1022098` plus this implementation:

```text
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/current \
  ./gradlew clean build --offline --no-daemon --console=plain
```

The clean build regenerated the SBE accessors and passed all 431 tests with
zero failures, errors or skipped tests. This includes 17 new Codec test cases
and 4 new real three-node integration cases. The integration cases run both
record and SBE strategies through typed write results, linearizable/local reads,
Leader replacement, follower rejoin, all-node restart with fresh StateMachines,
and no-quorum timeout behavior. Existing outer wire golden tests remain green.
The complete build took 10m 58s; this is build/test duration, not a performance
measurement. Benchmark was not included or run.

Architecture review: new production state is limited to immutable schema bindings
and a bounded construction builder. Existing Runtime/Server/Client orchestration
gained no fields, branches, worker or lifecycle responsibility. Generated business
types remain in application test fixtures. Strategy and Adapter reuse the existing
Codec contracts; Builder owns validated assembly. No generic service locator,
live-switching State hierarchy or new Gradle module was introduced.

These tests are bounded correctness evidence. They do not establish protocol
correctness for all executions, performance superiority, mixed-version schema
support, or migration of pre-existing record-encoded logs.

The subsequent configuration/SPI change and its full clean-build evidence are
recorded in [configuration verification](../../03-Configuration/12-Application-Codec.md#verified-configuration-snapshot).
