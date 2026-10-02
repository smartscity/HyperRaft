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
    - 1001
    - 1002
    - 1003
    - 1004

  discovery:
    nodes:
      - 1@127.0.0.1:8001
      - 2@127.0.0.1:8002
      - 3@127.0.0.1:8003
      - 4@127.0.0.1:8004
      - 5@127.0.0.1:8005

  storage:
    directory: ./data
```

Important:

```text
groups
```

describes the logical GroupIds known to the deployment/domain.

It does not mean the current Node manually hosts every listed Group.

Placement proposes the initial Cluster and Replica Nodes for a brand-new Group. Effective Membership determines actual hosting after creation.

The example is a one-Cluster local deployment. For multiple Clusters, `GroupManagement` needs complete topology and the common placement policy to calculate desired assignments; the local `cluster.id` does not describe other Clusters. The Starter binds stable inputs but neither calculates global assignments independently nor passes desired Placement into Core or `ServerConfig`. Existing Groups recover their effective Membership from storage.

## Node Example

```text
HYPERRAFT_NODE_ID=1
HYPERRAFT_ENDPOINT=127.0.0.1:8001
```

## Storage

Given:

```text
storage.directory = ./data
NodeId = 1
```

the runtime derives:

```text
./data/node-1
```

and then local Group directories.

## StateMachine Bean

Application supplies:

```java
@Bean
StateMachineFactory stateMachineFactory() {
    return groupId ->
            new AccountStateMachine();
}
```

Starter directly calls:

```java
HyperRaftServer.create(
        serverConfig,
        stateMachineFactory);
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
    StateMachineFactory)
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
                stateMachineFactory);

server.start();
```
