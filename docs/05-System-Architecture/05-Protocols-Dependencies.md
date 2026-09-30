# HyperRaft Protocols and Dependency Rules

## 7. Communication Protocols

| From | To | Protocol |
|---|---|---|
| Dashboard | `hyperraft-control` | HTTPS / REST |
| HyperRaft CLI | `hyperraft-control` | HTTPS / REST |
| Admin API | Control Service | Java API |
| Control Service | embedded `hyperraft-client` | Java API / Control API |
| Business Application | embedded `hyperraft-client` | Java API / Business API |
| `hyperraft-client` | HyperRaft Node | Aeron UDP / Client Protocol |
| HyperRaft Node | HyperRaft Node | Aeron UDP / Raft Peer Protocol |
| Leader Replica | Learner Replica | Aeron UDP / Log Replication |
| Kafka Sink | Kafka | Kafka Producer Protocol |
| Snapshot / Archive Adapter | Object Storage | S3-compatible API |
| Prometheus | Metrics Endpoint | HTTP / Prometheus Scrape |
| Business `MatchPushSink` | Independent Matching Group (via SDK) | Java API → Aeron UDP Client Protocol; stable EventPosition idempotency key |
| StateAgent / EventEmitter | Event delivery runtime | In-process deterministic event staging → recoverable EventEnvelope; **no network in apply** |
| StorageAgent | Local WAL / Snapshot | Filesystem / configured durability API |

## 8. Dependency Rules

### Client

`hyperraft-client` is the unified SDK.

Business API and Control API share:

- routing;
- discovery;
- transport;
- timeout;
- retry;
- request/response infrastructure.

They do not share authorization semantics.

### Control Plane

```text
hyperraft-control
→ hyperraft-client Control API
```

`hyperraft-control` does not depend on `hyperraft-runtime`.

### Authorization

Possessing the SDK does not grant management authority.

Control operations require an authenticated Principal with the required Permission.

### Core

`hyperraft-core` does not depend on:

- Spring MVC;
- Kafka;
- Prometheus;
- registry clients;
- Control Plane;
- Storage implementation;
- Transport implementation.

### Spring MVC

Spring MVC belongs to `hyperraft-control` external Admin API.

Spring MVC annotations and types do not enter Core, Domain Model, Runtime Agents, Storage, or Transport.

### Sink

Kafka and other downstream integrations implement contracts from `hyperraft-sink/spi`.

Kafka dependencies do not enter Raft Core.

### Discovery

Registry-specific NodeDiscovery implementations remain adapters outside Core.

### Observability

Prometheus/Grafana integration remains outside Core.

Hot Path metric recording uses the internal observability contract defined by `../12-Observability/00-README.md`.

## 9. Architecture Rules

```text
Business Application
→ hyperraft-client Business API
→ HyperRaft Cluster

Dashboard / CLI
→ hyperraft-control
→ hyperraft-client Control API
→ Authorization
→ HyperRaft Cluster
```

`hyperraft-client` is one SDK with different capability surfaces.

Business API provides only application traffic capabilities.

Control API provides management capabilities and requires explicit authorization.

Control Plane is a management product with Dashboard, Admin API, operational workflows, release management, and cluster management.

System Architecture does not define Agent/thread execution details; those belong to `../08-thread-model/00-README.md`.

System Architecture does not define detailed Control Plane use-case sequencing; that belongs to `../control-plane/` and `../flows/`.
