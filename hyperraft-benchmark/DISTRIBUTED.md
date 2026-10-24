# Independent-process Benchmark

Phase 2 reuses `BenchmarkRunner`, the Counter workload, both load models and
the raw result/Histogram schema. One independent Client JVM communicates with
3 or 5 independent Server JVMs using the production Aeron UDP paths. Every
process owns its MediaDriver and directory; each replica has distinct storage.
No durability, write-completion, retry or consistency setting is weakened.
The same-JVM topology and commands remain available.

Local macOS execution is validated by the [phase-2 evidence](evidence/phase2/README.md).
GitHub-hosted independent-process Smoke passed in
[run 40079102079](https://github.com/smartscity/HyperRaft/actions/runs/40079102079);
see the [raw-data analysis](evidence/hosted-smoke-analysis.md).
Linux CPU binding, SSH deployment, multiple physical
machines and independent devices remain **NOT_VERIFIED**. The
user confirmed no lab machines are available. JRaft is deferred. A deployment
plan, source review or synthetic test is not a successful remote experiment.

## Local and Actions Smoke

```bash
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:installDist
python3 -B scripts/benchmark/benchmark.py process-run \
  --suite hyperraft-benchmark/config/process-smoke.json \
  --output benchmark-results/process-smoke --data-root /tmp/hyperraft-process-data \
  --budget-seconds 1800
python3 -B scripts/benchmark/benchmark.py merge \
  --inputs benchmark-results/process-smoke --output benchmark-results/process-report --smoke
```

Use Java 21, Python 3.10+ and the installed distribution. Stale source/JARs fail
before launching. The two cases each use one Group, 32 B, one submitter, one
inflight, 5 s warmup, 10 s measurement and one repetition. `scenario.clients`
counts submitter threads **inside the one Client JVM**, not Client processes.
Multiple simultaneous Client JVMs are not implemented in phase 2.

`process-open-smoke.json` additionally exercises 3 Servers, two Groups, 128 B,
two submitters, four inflight and an open-loop rate of 2 requests/s. Its warmup
and measurement are also 5/10 s. Use the same commands with that suite and a
different output directory. Intended-send latency and unsent schedule slots
retain the existing coordinated-omission policy. Independent-process scale
beyond these 1/2-Group cases is not validated; the 100-Group regression test
still uses the same-JVM topology, and >100 Groups are rejected by the planner.

The launcher uses `-Xms128m -Xmx512m -XX:ActiveProcessorCount=2` after the
distribution defaults; actual arguments are retained. ActiveProcessorCount
limits JVM ergonomics, **not physical CPU affinity**. Local CPU/storage are
shared. Ambient JVM option injection is removed. The diagnostics listener is
bounded to 16 connections, two managed workers, 16 queued tasks, bounded
headers and request/response timers. JDK HTTP server properties are documented
in the [Java 21 HTTP module](https://docs.oracle.com/en/java/javase/21/docs/api/jdk.httpserver/module-summary.html);
the pinned Temurin implementation converts maxReqTime/maxRspTime from seconds.

`benchmark-quick.yml` has a two-shard `process-smoke` job and a `process-report`
collector. Each shard gets one hosted runner and executes its entire cluster
there. Matrix jobs are **separate experiments**, not nodes of the same Raft
cluster. Raw artifacts include the workflow attempt number and survive failed
jobs. Markdown/HTML and history are generated separately from same-JVM quick
results. Correctness/cleanup failures fail the job; TPS is not a strict gate.

Standard hosted jobs run in separate fresh VMs; this fits local-process Smoke.
For fixed hardware or multi-machine experiments, Actions can be the scheduler
for a dedicated self-hosted controller and its SSH-connected lab machines.
See [GitHub runner reference](https://docs.github.com/en/actions/reference/runners/github-hosted-runners)
and [self-hosted runners](https://docs.github.com/en/actions/concepts/runners/self-hosted-runners).
This hosted run validates Smoke, not a remote multi-machine performance baseline.
Nightly/release still use the phase-1 same-JVM profiles.

## Concurrency / Inflight diagnostic

Actual hosted execution: [48-case result and analysis](evidence/hosted-gradient-2026-10-24/README.md),
with 279,456 successful requests and zero failure/backpressure/UNKNOWN_OUTCOME.
The load-window gains and CPU/I/O contention are descriptive evidence, not
dedicated-hardware capacity or a formal baseline.

Opt in through `workflow_dispatch` input `process_gradient=true`, or the PR
label `benchmark-gradient` (opened/synchronize/reopened/labeled events). Remove
the label after the experiment to keep later PR updates lightweight. Each of
two fresh runner allocations executes the whole 3/5-Server gradient serially;
the jobs are not cluster members. The full recipe and budget are owned by
[Benchmark-Platform](../docs/engineering/Benchmark-Platform.md#hosted-concurrency--inflight-diagnostic-2026-10-24).

```bash
python3 -B scripts/benchmark/gradient.py run --order forward \
  --output benchmark-results/gradient-forward \
  --data-root /tmp/hyperraft-gradient --budget-seconds 3300
python3 -B scripts/benchmark/gradient.py report \
  --inputs benchmark-results/gradient-forward --output benchmark-results/gradient-report
```

Repeat with `--order reverse` on another allocation. All six C/I points run on
each host, with 10 s warmup + 20 s measurement and two reversed-order blocks.
Concurrency means submitter threads; inflight is the **total** async window.
Reports keep allocations separate and include per-point ranges, raw histogram
mean bounds, observed inflight, JVM CPU and 1 Hz Linux host observations.
Visible cgroup-root counters are labelled by scope and are not assumed to
describe every parent/nested quota. Missing Linux metrics stay UNKNOWN on macOS.
Formal comparisons remain NOT_COMPARABLE; no dedicated machine or network
experiment has been performed by this recipe. Original success/cleanup checks
and server durability, apply and consistency settings are unchanged.

## Multi-machine inventory and deployment

Copy `config/process-lab.example.json` outside the checkout and replace every
example address, SSH alias and hardware/storage identity. No SSH password,
private key or token belongs in this file. The controller uses existing SSH
configuration with BatchMode and strict known-host verification; agent
forwarding and connection forwarding are disabled.

Each lab host needs Linux, Python 3.10+, the exact Java 21 installation named by
`javaHome`, an existing writable benchmark-only `root`, at least 1024 open FDs
and 2 GiB free. `root` and its ancestors cannot be symlinks. This minimum is not
a proven large-matrix resource bound. `cpuSet` must be available to the SSH
account: the worker calls the kernel affinity API and records the child's
observed mask. Co-located Client/Server processes must have disjoint masks.
Reserve physical cores/SMT siblings and remove competing work separately;
operator IDs and disjoint logical masks alone do not prove hardware isolation.

Use separate Client machines and distinct persistence devices for formal lab
work. Place each Server `root` on its intended device and record device/model,
firmware/mount settings in the inventory behind `storageId`. The actual
filesystem/device, CPU, memory, OS, JDK, arguments and Aeron version are also
captured inside every JVM. Change environment IDs whenever setup changes.

Permit bidirectional lab UDP between all Server `port` endpoints and the
Client `replyPort`, plus Aeron's return/control traffic. The Client must reach
each Server's TCP `controlPort`. These diagnostic ports are loopback or isolated
private-lab HTTP, authenticated by a fresh per-run token; they have no mutation
API. Use a private lab network/VPN with firewall access limited to the benchmark
hosts. Do not expose them as public administrative endpoints.

```bash
# Pure local validation; no SSH connections or JVM launches.
python3 -B scripts/benchmark/benchmark.py process-run \
  --suite hyperraft-benchmark/config/process-smoke.json \
  --inventory /absolute/lab-inventory.json --dry-run \
  --output benchmark-results/deployment-plan --data-root /tmp/benchmark-controller

# Actual deployment; run only against your configured benchmark lab.
python3 -B scripts/benchmark/benchmark.py process-run \
  --suite hyperraft-benchmark/config/process-smoke.json \
  --inventory /absolute/lab-inventory.json \
  --output benchmark-results/lab-run --data-root /tmp/benchmark-controller \
  --budget-seconds 7200
python3 -B scripts/benchmark/benchmark.py merge \
  --inputs benchmark-results/lab-run --output benchmark-results/lab-report
```

An inventory has exactly 3 or 5 Servers. A 3-replica case uses the first three;
a 5-replica case requires all five. All hosts share the same installed artifact
manifest, run-specific Cluster ID, group membership, payload codec and case.
The controller transfers a SHA-256-verified, bounded archive containing only
the distribution and benchmark scripts, then each worker verifies every
installed artifact. It never transfers repository credentials or existing data.
The worker verifies artifact bytes again after the child closes.

Each worker owns one live JVM handle over a dedicated SSH session. The JVM's
storage is `<root>/<run-id>-<role>/process/data`, with framework node/group
subdirectories. Startup refuses existing data. It reports readiness only after
Server/HTTP start; actual authenticated and unauthenticated probes are retained.
The Client then waits for a unique leader per Group, primes routes and verifies
all replicas before measuring. Startup, process lifetime, observation size,
SSH operations and collection size have bounds. The scheduler budgets additional
cleanup per process (45 s local, 240 s SSH) and 180 s SSH deployment overrun
allowance beyond each planned case timeout.

## Failure handling, sharding and collection

`--shards N --shard I` retains the phase-1 assignment of complete scenario
repetitions. Re-run a failed shard into a new output directory, then pass both
directories to `merge`. The latest attempt wins, including later failures;
missing shards stay INCOMPLETE. The full source fingerprint and plan must match.
Actions' re-run failed jobs provides shard retries. `process-run --resume` is
deliberately rejected: unknown physical environment cannot justify silently
reusing old successful measurements. `--dedicated` is also rejected in this
phase; it would imply a formal comparison contract not yet validated remotely.

Normal exit and controller cancellation stop the exact owned children, await
graceful Server close, gather evidence, then remove their run directories. A
forced kill or uncertain cleanup invalidates the attempt. The launcher does
not signal PIDs read from a file and never deletes an operator's base directory.
SIGKILL/host failure cannot be handled locally. If an SSH session is lost, the
remote worker closes its child and retains its directory for manual recovery;
the controller reports remote cleanup UNKNOWN. Servers additionally have a
bounded lifetime. Inspect the recorded recovery directory and live processes
before manually collecting/removing it. No automatic reconnect can accidentally
take over an unrelated PID.

Collected artifacts exclude private deployment/token files, transient Aeron
buffers and WAL files. They retain the full case and endpoint manifest, source
and binary fingerprints, process launch/ready/stop facts, authentication probes,
raw successful latency bins, counts, final business counters, per-process
metadata, phase observations, logs and cleanup outcomes. Every collected file
is checksum-bound. The offline merger repeats identity, all-replica counter,
leadership and cleanup checks; a Java `valid=true` alone cannot pass a receipt.

`process-metrics.json` derives each Server's CPU core-percent, GC and allocation
deltas from that Server's monotonic clock. Observation intervals are adjacent
phase snapshots, not synchronized cross-machine windows. The regular result's
CPU/GC/allocation fields and notifications refer to the Client JVM only.
Remote observations poll sequentially from the Runner thread at roughly 100 ms
and are outside request callbacks; their overhead remains part of this topology.
Force latency and queue-wait latency remain UNKNOWN. Commit-to-apply backlog is
an entry count, not a latency measurement.

`isolation=UNKNOWN` intentionally prevents formal cross-version comparison in
phase 2. Process reports can be archived and placed in history with the existing
`archive` / `history` commands, but cannot establish a performance regression or
capacity claim. Multi-machine acceptance must first prove actual deployment,
hardware identity, CPU/device isolation and business results on that lab.
