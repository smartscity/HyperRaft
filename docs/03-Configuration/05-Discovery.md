# Discovery

## Goal

Supply a transport-independent snapshot of current Cluster and Node topology. [HyperRaftDiscovery and Registry](../05-Code-Level-Design/14-Discovery/01-HyperRaft-Discovery.md) own the contract.

```java
HyperRaftDiscovery discovery = () -> configuredRegistry;
```

Registry contains Cluster-to-Node membership, NodeId-to-Node address facts, and each Node's Transport provider name. It can be replaced atomically as topology or Endpoints change, but contains no Group assignment or Replica role. A local configuration might list:

```text
Cluster-A: Node-1@127.0.0.1:8001, Node-2@127.0.0.1:8002, Node-3@127.0.0.1:8003
Cluster-B: Node-4@127.0.0.1:8004, Node-5@127.0.0.1:8005
Provider: aeron
```

The Control Plane supplies topology facts to a Discovery implementation. Desired Group placement and effective Group membership remain distinct. The Client's internal `ClientRouter` keeps bounded Leader hints for Groups and selects configured bootstrap Nodes. It does not store authoritative Group-to-Cluster assignment, Follower or Learner roles. The receiving Server remains authoritative for its own effective Membership and role.

Future Nacos, Etcd, and Consul implementations belong in separate adapter modules. Their addresses, credentials, and watch policy remain adapter configuration. They never enter `TransportConfig` or Core `Node`.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# Discovery

## Goal

Supply a transport-independent snapshot of current Cluster and Node topology. [HyperRaftDiscovery and Registry](../05-Code-Level-Design/14-Discovery/01-HyperRaft-Discovery.md) own the contract.

```java
HyperRaftDiscovery discovery = () -> configuredRegistry;
```

Registry contains Cluster-to-Node membership, NodeId-to-Node address facts, and each Node's Transport provider name. It can be replaced atomically as topology or Endpoints change, but contains no Group assignment or Replica role. A local configuration might list:

```text
Cluster-A: Node-1@127.0.0.1:8001, Node-2@127.0.0.1:8002, Node-3@127.0.0.1:8003
Cluster-B: Node-4@127.0.0.1:8004, Node-5@127.0.0.1:8005
Provider: aeron
```

The Control Plane supplies topology facts to a Discovery implementation. Desired Group placement and effective Group membership remain distinct. Dynamic `GroupId -> ClusterId`, Leader, Follower, and Learner information belongs to the Client's internal `ClientRouter` state, not Registry. The receiving Server remains authoritative for its own effective Membership and role.

Future Nacos, Etcd, and Consul implementations belong in separate adapter modules. Their addresses, credentials, and watch policy remain adapter configuration. They never enter `TransportConfig` or Core `Node`.

</details>
