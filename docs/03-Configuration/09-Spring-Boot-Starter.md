# Spring Boot Starter configuration

`HyperRaftProperties` binds the current `hyperraft.*` namespace. This adapter
requires `cluster.id`, local `node.id` and `node.endpoint`, at least one peer,
and at least one Group. IDs are String values. The local Node must appear in
the peer registry and in each Group it hosts.

## Current property groups

| Property | Meaning / default |
| --- | --- |
| `hyperraft.cluster.id` | Required Cluster String identity. |
| `hyperraft.node.id`, `hyperraft.node.endpoint` | Required local Node ID and `host:port`. |
| `hyperraft.peers` | Map from Node ID to `host:port` or `aeron:udp?endpoint=host:port`. |
| `hyperraft.group-id` | Single-Group compatibility shorthand; uses all configured peers as voters. Cannot be combined with `groups`. |
| `hyperraft.groups[].group-id`, `.voters[]` | Explicit bootstrap Group IDs and voter IDs. Each voter must be a configured peer. |
| `hyperraft.election.timeout-min`, `.timeout-max`, `.heartbeat-interval` | Default 300 ms, 600 ms, 100 ms. |
| `hyperraft.transport.provider`, `.aeron-directory`, `.embedded-driver`, `.peer-stream-id`, `.outbound-capacity`, `.send-timeout-millis` | Current Aeron settings and their `HyperRaftProperties.Transport` defaults. |
| `hyperraft.storage.directory`, `.segment-bytes` | Default `./data` and 16 MiB. |
| `hyperraft.codec` | `record` (default) or `sbe`; paired business request/result encoding. See [Codec configuration](12-Application-Codec.md). |

For example, a three-voter single Group may bind:

```yaml
hyperraft:
  cluster:
    id: example
  node:
    id: node-1
    endpoint: 127.0.0.1:19001
  group-id: account-a
  peers:
    node-1: aeron:udp?endpoint=127.0.0.1:19001
    node-2: aeron:udp?endpoint=127.0.0.1:19002
    node-3: aeron:udp?endpoint=127.0.0.1:19003
  storage:
    directory: ./data
```

The mapper constructs `ServerConfig` with the configured bootstrap Group map,
Discovery registry, Election settings, Aeron transport, and fixed Storage
settings. Existing durable Group state is recovered during Server assembly;
Discovery topology does not override effective Raft membership. The Starter
does not compute desired Placement or register an independent metrics exporter.

Auto-configuration accepts one `StateMachine` Bean for a single Group or one
Core `StateMachineFactory` Bean for any number of Groups. Both together are
rejected; neither is required for Raft-only mode. With a business Bean it
calls `HyperRaftServer.createTyped` with the configured codec selection.
With `record`, optional `CommandCodec` and `QueryCodec` Beans retain explicit
override behavior. With `sbe`, business mappings are discovered through
`SbeSchemaProvider`; explicit Codec Beans conflict and fail startup. The starter
includes SnakeYAML for YAML file loading as well as standard properties binding.
It does not auto-create a Client; application Client builders can consume
`HyperRaftProperties.getCodec()` to share the selection. The Spring lifecycle starts and
closes the Server. The Starter's current properties do not expose the
Server-local Observability endpoint; no Micrometer binder is created here.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# Spring Boot Starter

## Goal

Use `hyperraft-spring-boot-starter` only for stable configuration binding, assembly, lifecycle management, and Micrometer integration.

Core remains framework-neutral.

## Module Boundary

```text
Spring Boot Application
        ↓
hyperraft-spring-boot-starter
        ↓
hyperraft-server
        ↓
runtime / consensus / transport / storage / discovery
        ↓
hyperraft-core
```

Core modules must not depend on Spring.

## Starter Responsibilities

```text
bind external properties
resolve ClusterId
resolve local Node
assemble HyperRaftDiscovery with Registry topology
bind logical GroupIds
assemble Storage
create HyperRaftServer
inject StateMachineFactory
collect application PayloadCodec Beans
manage lifecycle
bind HyperRaft metrics to MeterRegistry
```

Starter does not implement:

```text
Placement algorithm
Raft election
Membership change
Leader balance
ReadIndex internals
Aeron internals
```

## Stable Example Configuration

```yaml
hyperraft:
  cluster:
    id: PROD-HK-03

  node:
    id: ${HYPERRAFT_NODE_ID}
    endpoint: ${HYPERRAFT_ENDPOINT}

  groups:
    - "group-1001"
    - "group-1002"
    - "group-1003"
    - "group-1004"

  discovery:
    nodes:
      - "node-1@127.0.0.1:8001"
      - "node-2@127.0.0.1:8002"
      - "node-3@127.0.0.1:8003"
      - "node-4@127.0.0.1:8004"
      - "node-5@127.0.0.1:8005"

  storage:
    directory: ./data
```

Important:

```text
groups
```

describes the logical GroupIds known to the deployment/domain.

It does not mean the current Node manually hosts every listed Group.

Placement proposes the initial Cluster and Replica Nodes for a brand-new Group. The durable hosting catalog determines local Replica lifecycles; recovered effective membership and admission determine protocol eligibility, including the fence on prepared joiners.

The example is a one-Cluster local deployment. For multiple Clusters, `GroupManagement` needs complete topology and the common placement policy to calculate desired assignments; the local `cluster.id` does not describe other Clusters. The Starter binds stable inputs but neither calculates global assignments independently nor passes desired Placement into Core or `ServerConfig`. Existing Groups recover their effective Membership from storage.

## Node Example

```text
HYPERRAFT_NODE_ID=node-1
HYPERRAFT_ENDPOINT=127.0.0.1:8001
```

## Storage

Given:

```text
storage.directory = ./data
NodeId = node-1
```

the runtime derives:

```text
./data/node-1
```

and then local Group directories.

## StateMachine and PayloadCodec Beans

Application supplies:

```java
@Bean
StateMachineFactory stateMachineFactory() {
    return groupId ->
            new AccountStateMachine();
}
```

Application also supplies one `PayloadCodec<T>` Bean per concrete Command, Query, and query-result type used on the wire. These codecs have stable type IDs and are shared as stateless serializers; they are not Group StateMachine instances. The [RPC codec contract](../05-Code-Level-Design/06-Transport/03-Message-Codec-Handler.md) defines their signatures. Starter gathers these Beans without adding YAML properties or a ClientConfig-style wrapper.

Starter directly calls:

```java
HyperRaftServer.create(
        serverConfig,
        stateMachineFactory,
        applicationPayloadCodecs);
```

## Metrics

Spring Boot already owns `MeterRegistry` and exporter lifecycle.

The Starter binds HyperRaft's internal metrics to that registry and leaves HTTP export to Actuator; it does not start HyperRaft's standalone exporter in this mode.

Starter only binds HyperRaft metrics:

```text
Spring MeterRegistry
    ↓
HyperRaftMeterBinder
```

Do not expose HyperRaft-specific:

```text
metrics-enabled
metrics-port
```

in ordinary Starter configuration.

## Assembly Flow

```text
SpringApplication
    ↓
HyperRaftAutoConfiguration
    ↓
bind HyperRaftProperties
    ↓
resolve ClusterId
resolve Node
resolve GroupIds
assemble Discovery
make configured GroupIds/topology available to GroupManagement
resolve Node-local Storage
    ↓
HyperRaftServer.create(
    ServerConfig,
    StateMachineFactory,
    Collection<PayloadCodec<?>>)
    ↓
HyperRaftLifecycle.start()
```

Placement and Raft runtime continue below the Starter boundary.

## Plain Java

Spring is optional.

Core usage remains:

```java
HyperRaftServer server =
        HyperRaftServer.create(
                serverConfig,
                stateMachineFactory,
                applicationPayloadCodecs);

server.start();
```

</details>
