# Application codec configuration

`CodecFormat` selects business Command, Query and result encoding together at
startup. It is independent of `hyperraft.transport.provider` and never changes
Aeron or the outer RPC/Peer protocol. The default is `RECORD`; `SBE` is opt-in.

Spring Boot binds:

```yaml
hyperraft:
  codec: sbe # record (default) or sbe
```

The same property can be supplied as `hyperraft.codec=sbe` in properties or
`--hyperraft.codec=sbe` on the application command line. Unknown values fail
property binding. Starter includes SnakeYAML for
[Spring Boot YAML loading](https://docs.spring.io/spring-boot/3.3/reference/features/external-config.html#features.external-config.yaml).
Java applications use `ServerConfig.withCodec(CodecFormat.SBE)`
and `HyperRaftClient.builder().codec(CodecFormat.SBE)`. Applications own their
non-Spring configuration binding; the framework does not read global system
properties or introduce a second file loader. The starter assembles the Server;
it does not auto-create a Client. A Client in that application can consume
`HyperRaftProperties.getCodec()` through the same builder setting.

`ApplicationCodecs` owns selection and paired assembly before storage or network
resources open. The existing explicit CommandCodec/QueryCodec overrides remain
available with RECORD for compatibility. SBE plus an explicit override fails
startup instead of constructing a mixed pair or silently ignoring configuration.
SBE requires typed StateMachines; Raft-only Server creation rejects that setting.

Applications package an `SbeSchemaProvider` implementation and its
`META-INF/services/io.hyperraft.transport.codec.sbe.SbeSchemaProvider` descriptor.
It registers application-owned request/result mappings through `SbeCodecs.Builder`.
All providers visible to the startup thread context class loader contribute to
one bounded registry (at most 1024 providers and 1024 request bindings). Missing
providers, an empty combined registry, conflicting mappings, malformed provider
descriptors and provider failures fail startup. RECORD never loads SBE providers.
This is standard [Java ServiceLoader discovery](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/ServiceLoader.html).

Changing this property chooses an already packaged implementation. It does not
generate a business schema, infer missing mappings, renegotiate a running
connection, or migrate logs. Client and all replicas require compatible codecs
and mappings. Commands are persisted as encoded payloads: changing the codec for
existing data requires a separately designed migration. Use isolated data roots
when comparing implementations. SBE payload rules and mapping examples belong to
the [owning Codec contract](../05-Code-Level-Design/06-Transport/04-SBE-Application-Codecs.md).

## Design and acceptance

| Concern | Pattern | Decision |
| --- | --- | --- |
| Select two existing business encodings | Strategy | Reuse CommandCodec/QueryCodec; one startup selection for both. |
| Configuration, discovery and validation | Factory | ApplicationCodecs and SbeCodecs.load own assembly, with no live state. |
| Business-generated bindings | Adapter / SPI | SbeSchemaProvider contributes mappings; business owns fields and schemas. |
| Mutable registration | Builder | Reuse bounded builder, publish immutable registry. |
| Runtime changes | State | Not introduced; configuration is fixed for each instance. |

Client/Server facades retain orchestration only. Core/Consensus acquire no
infrastructure dependency, worker, queue or codec-mode branch. No lifecycle
resources are allocated by discovery. Acceptance covers both configuration values,
legacy overrides, fail-fast discovery/configuration errors, Spring binding,
real Aeron read/write results, restart replay, failover and no-quorum behavior.
Benchmark remains NOT RUN. Executed validation is recorded below.

Architecture review: the selection and discovered registration builder are startup
objects. Client/Server receive the resolved pair and retain no ServiceLoader or
provider. There is one new Client builder setting and one immutable ServerConfig
component; no existing Core class gains mutable fields. Existing ServerConfig
constructors are retained with RECORD defaults; a validated copy method avoids
requiring callers to repeat the complete constructor to select a codec. Existing
builders and assemblers are reused instead of introducing a second general
configuration builder or a runtime mode hierarchy. Core/Consensus import scanning
and production-JAR inspection confirm no SBE business fixture/provider leakage.

## Verified configuration snapshot

Verified on 2026-10-17 against base `1022098` plus the SBE and configuration
worktree changes:

```text
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/current \
  ./gradlew clean build --offline --no-daemon --console=plain
```

BUILD SUCCESSFUL in 11m 4s; 87 tasks executed. The modules executed by this
invocation report 446 tests, zero failures/errors/skips. Old reports belonging
to excluded modules are not counted. No Benchmark task was included or run.

Configuration coverage adds 15 cases: six selection/SPI tests, two Client
fail-before-assembly tests and seven Spring tests. Spring reads actual YAML and
properties files for both RECORD and SBE, performs real RPC command/query/result
round trips and closes resources. Invalid values, explicit-override conflicts
and SBE without a StateMachine fail before storage is created. The existing four
SBE integration invocations now select codecs through public configuration and
SPI on independent clients/replicas, including three-node failover, all-node
restart with fresh StateMachines and log replay, and no-quorum behavior.

The full integration suite contains 160 passing cases. These are correctness
regression results, not evidence of SBE performance superiority or mixed-format
log migration. Startup checks validate supplied mappings; they cannot infer every
possible business operation. Both deployment compatibility and future Benchmark
selection remain subject to their explicit contracts.
