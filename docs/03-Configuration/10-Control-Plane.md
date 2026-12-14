# Standalone Control process configuration

`hyperraft-control-app` is an optional process. It does not start a Raft
Server. It creates one bounded `ControlClient` against an existing Aeron
deployment, one HTTPS Admin listener, one shared Control operation lane, and
one Rebalance lane and one managed inventory observation worker. The app expects an existing external Aeron media driver;
it never embeds a second driver in the Cluster process.

Run `./gradlew :hyperraft-control-app:installDist --offline` and start
`hyperraft-control-app/build/install/hyperraft-control-app/bin/hyperraft-control-app
<config.json>`. The only command argument is a UTF-8 JSON configuration file
of at most 128 KiB. For example:

```json
{
  "clusterId": "cluster-a",
  "nodes": [
    {"id": "node-1", "host": "127.0.0.1", "port": 20101},
    {"id": "node-2", "host": "127.0.0.1", "port": 20102},
    {"id": "node-3", "host": "127.0.0.1", "port": 20103},
    {"id": "node-4", "host": "127.0.0.1", "port": 20104},
    {"id": "node-5", "host": "127.0.0.1", "port": 20105},
    {"id": "node-6", "host": "127.0.0.1", "port": 20106}
  ],
  "groups": ["group-1"],
  "completeGroupInventory": true,
  "telemetryOrigins": {
    "node-1": "http://127.0.0.1:9101",
    "node-2": "http://127.0.0.1:9102",
    "node-3": "http://127.0.0.1:9103"
  },
  "aeron": {
    "directory": "/var/run/hyperraft/aeron",
    "peerStreamId": 2001,
    "outboundCapacity": 2048,
    "sendTimeoutMillis": 2000,
    "maxPending": 256
  },
  "reply": {"host": "127.0.0.1", "port": 20500},
  "listen": {"host": "127.0.0.1", "port": 8443},
  "tls": {
    "keyStore": "/etc/hyperraft/control.p12",
    "passwordEnvironment": "HYPERRAFT_CONTROL_TLS_PASSWORD"
  },
  "metadataDirectory": "/var/lib/hyperraft/control",
  "keys": [{
    "principalId": "ops",
    "role": "OPERATOR",
    "scopeKind": "CLUSTER",
    "credentialEnvironment": "HYPERRAFT_CONTROL_OPS_KEY"
  }]
}
```

The topology is illustrative; a deployment must list every actual Node and
Group before asserting complete inventory. Keys are supplied through named environment
variables, are at least 32 characters, and are never included in JSON. Roles
are `VIEWER`, `OPERATOR`, and `ADMIN`; scope kinds are `CLUSTER`, `NODE`, and
`GROUP`. Node/Group grants additionally require `scopeId`. The internal
`control-recovery` principal is scoped to the configured Cluster and has no
external credential. TLS uses the supplied PKCS#12 keystore and its password
environment variable. Keep the Admin listener behind a trusted deployment
network policy.

`completeGroupInventory` is false by default. Set it true only if `groups`
is a complete authoritative list for this Cluster; Node drain refuses
admission otherwise. The current Discovery Registry cannot verify this
claim. The metadata directory must be local to one Control process and
support atomic same-directory rename and directory force. A lock prevents
concurrent writers. It contains versioned Node drain intent, operation
admission receipts, and a forced audit journal with a 64 MiB current segment
and one rotated predecessor. Runtime Raft Membership, Leader, term, and log
indices never appear in the configuration.

`telemetryOrigins` is optional and defaults to an empty map. Keys must name
configured Nodes; values are fixed HTTP(S) origins without a path, query,
fragment or embedded credentials. They point at each existing Server exporter,
not its Aeron endpoint. The Control backend alone probes these URLs; they are
not browser-supplied. Unlisted Nodes report NOT_CONFIGURED. HTTP exporters
belong on the trusted operator network; HTTPS uses the JVM trust store and
normal hostname validation, with redirects disabled. The Console proxies no
arbitrary upstream paths. Configuring exporters does not grant new mutation
permissions or enable a Control-owned metrics exporter. See the
[read model](../05-Code-Level-Design/12-Control-Plane/06-Management-Read-Model.md)
for collection and cache bounds.

The CLI uses `HYPERRAFT_ADMIN_KEY` and the HTTPS API. The Dashboard is served
at `/dashboard`; it asks for a key in the browser and retains it only in page
memory. See the
[Admin API contract](../05-Code-Level-Design/12-Control-Plane/05-Admin-API.md).

Ticketed leadership governance is enabled by an additional `governance` object:

```json
{
  "governance": {
    "storeId": "04b2a970-b51b-4cd7-86da-af205489f7c9",
    "initialize": false,
    "maintainedAdminVersionFloor": 6
  }
}
```

Choose and retain a deployment-specific UUID; the example is illustrative.
Set `initialize: true` only for the explicit first enrollment of the metadata
directory, then use `false` on subsequent starts. Missing or corrupt files in
a used store never create an empty replacement. Omitting `governance` leaves
the new transfer capability disabled; the old one-step transfer still rejects
with `TRANSFER_API_UPGRADE_REQUIRED`.

The version floor is an operator-maintained deployment invariant, not a
negotiated Raft setting. Every current Voter must first positively report the
S1 capabilities. Persisted positive checks may subsequently cover an offline
Voter only while deployments and replacements continue to meet this floor.
Source and selected target capabilities are checked again. Downgrading a Voter
below that floor is unsupported; declaring a floor does not replace initial
checks. No external etcd or additional worker pool is created.

`OPERATOR` can transfer, check and retire requests. The final manual
`REVALIDATE_TERM` action additionally requires `LEADERSHIP_RECOVERY`, currently
granted to `ADMIN`. It may interrupt writes and never runs automatically.

From an installed distribution, run the CLI class with the packaged JARs:

```bash
java -cp 'hyperraft-control-app/build/install/hyperraft-control-app/lib/*' \
  io.hyperraft.control.cli.HyperRaftCli https://127.0.0.1:8443 cluster
```

The transfer CLI exposes the same operation-bound sequence:
`leadership-prepare <group> <target> <key>`, followed by read-only
`leadership-state <operationId>` and, while PREPARED,
`leadership-execute <operationId> <key>`. Each invocation sends once.
`leadership-recover <operationId> CHECK|RETIRE <key>` is explicit and bounded.
For the last-resort normal election, use
`leadership-recover <operationId> REVALIDATE_TERM <key> <operationRevision> --accept-write-interruption`.
Read the write-impact warning in the [owning recovery contract](../05-Code-Level-Design/12-Control-Plane/17-Leadership-Transfer-Operations.md#53-对正常写入的影响).
The old CLI `leadership` command is no longer an execution entry point.

## R3-S2.2 governed deployment

S2 requires explicit feature enablement and a deployment-bound
`expectedStoreId` for the existing local metadata directory. The same identity
is enrolled as the sole governance authority on participating Servers; it is
not a credential or an HA election mechanism. Enabling the feature requires
the [wire upgrade checks](../05-Code-Level-Design/06-Transport/06-S2-Governed-Admin-Wire.md)
and explicit store initialization. A used store missing its manifest/image
must fail governance readiness rather than bootstrap an empty replacement.
Disabled or unsupported S2 does not silently fall back to unbound Rebalance.

Budgets and storage bounds are defined by their
[owners](../05-Code-Level-Design/12-Control-Plane/20-Rebalance-Plan-Persistence.md),
not inferred from deployment size. Configuring identity or a deadline does not
set Raft term, membership, or an operation phase. No automatic Control failover,
external etcd, service deployment or automatic recovery election is introduced.
S1 and S2 include Server enrollment, hosting v2, governed Admin owners, durable
Control APIs/execution/recovery, CLI and MGT. Current progress and validation are
recorded in [the implementation log](../05-Code-Level-Design/12-Control-Plane/22-S1-S2-Implementation.md).

Embedded Servers opt in with `ServerConfig.withGovernance(new GovernanceSettings(authorityId, initialize))`.
Spring deployments bind the same inputs:

```yaml
hyperraft:
  governance:
    authority-id: 00000000-0000-0000-0000-000000000001
    initialize: false
```

Replace the example UUID with the Control store identity. `initialize=true` is
an explicit first-enrollment/v1-migration permission; subsequent startup normally
uses false. It cannot reset a used or missing catalog. Removing the configuration
after v2 enrollment fails startup; it does not restore bare mutation admission.
The local Node storage lease remains held through accepted I/O shutdown.


S2 activation uses the same explicit `governance.storeId` authority with
`maintainedAdminVersionFloor: 7`. Floor 6 enables S1 only. Raising the declared
floor requires every participating Server and replacement binary to support v7
and hosting v2; the runtime capability checks still run. First activation also
requires explicit `initialize: true` to publish the S2 manifest and empty root;
subsequent starts use `initialize: false` with the same directory and store ID.
An existing used root cannot be recreated from an empty directory.

In S2 mode, direct membership mutation, legacy immediate Rebalance and Node
Drain return `UPGRADE_REQUIRED`; pending legacy Drain is not resumed at startup.
Use the saved-plan API for the reviewed Group moves. Snapshot reads/capture and
independent S1 leadership transfer remain separate capabilities. Shutdown joins
S2 workers and inline S1 children before closing S1 and releasing the metadata
lock. Startup restores both journals and their exclusions without sending Start.


For selected Groups in one region, add the optional
[three-zone inventory and policies](13-Topology-And-Protection.md) to the
existing `governance` object. Keep the same store and explicit enrollment.

S2 CLI commands (the first argument is always the HTTPS Control origin):

```text
rebalance-preview <request.json> <key>
rebalance-plan <planId>
rebalance-plan-groups <planId> <offset> <limit>
rebalance-plan-nodes <planId> <offset> <limit>
rebalance-execute <planId> <planRevision> <digest> <key>
rebalance-recover <operationId> <CHECK|RETIRE|RESUME|CLOSE> <operationRevision> <key>
rebalance-cancel <operationId> <operationRevision> <key>
```

The preview file uses the closed HTTP request schema and the same 16 KiB bound.
Transport failure ends that CLI invocation; inspect the original plan/operation
before deciding on another explicit request. Recovery never authorizes an
implicit election or a replacement plan.
