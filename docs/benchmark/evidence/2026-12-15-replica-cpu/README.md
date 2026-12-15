# Replica callbacks in the prior JVM profile

[Aggregate and hashes](summary.json) cover one HyperRaft JVM from
startup through warmup, 4,096 preloaded requests, a 1,024-request case,
verification and teardown. All four matrix checks passed. The profile
used the prior [cpu variant](../../analysis/2026-12-15-write-ablation/evidence/empty/run.json)
with peer fan-out enabled, 64 outstanding, shared history and three
loopback nodes. The environment recorded `ff2bc94` and a dirty worktree.
The runtime JAR was identified separately by SHA-256.

Of 406,060,952 bytes of whole-process JFR allocation sample weight,
5,549,592 had a visible `ReplicaAgent.step` frame. All were on threads
named `hyperraft-node-[1-3]-2`. The matching runtime JAR's `javap -c -l`
output places the following sampled `ReplicaAgent$$Lambda` objects at
bound method references.

| Site in the prior ReplicaAgent | Bytecode indices | Samples | Weight in bytes |
| --- | --- | ---: | ---: |
| Batch callbacks, lines 142–143 | 1204, 1218, 1232, 1246 | 72 | 4,171,112 |
| ACK callbacks, lines 93 and 105 | 346, 360, 599, 613 | 13 | 462,912 |

The line 142 total also includes 41,688 bytes of peer work at the
`drainBatch` invocation. Only the first five exported frames are
considered. Each sample contributes once at the first matching frame.
JFR weights estimate allocation volume and cannot establish exact object
counts or savings per write. The worker suffix accounted for 11.13% of
the sum of emitted `ThreadCPULoad` user and system fractions across the
recording. JIT threads accounted for 44.74%. Sample intervals and thread
lifetimes vary. Neither the load sums nor the allocation weights measure
CPU time spent in callbacks. No treatment effect or JRaft comparison
can be inferred here.

## Reproduction

Raw JFR, paths and VM logs stay outside the repository. To collect a new
profile from the repository root, use an authorized short run, JDK 21
and the benchmark distribution built at the prior revision. The output
directory must be new. Rebuilds and sampling can change the hashes and
results. The extraction command alone reads an existing profile offline.

```sh
scripts=docs/benchmark/evidence/2026-12-15-replica-cpu
out="$(mktemp -d)/profile"
python3 -B "$scripts/profile.py.txt" --run "$out"
python3 -B "$scripts/extract.py.txt" "$out"
lib=hyperraft-benchmark/build/install/hyperraft-benchmark/lib
"$JAVA_HOME/bin/javap" -p -c -l -classpath "$lib/*" io.hyperraft.runtime.replica.ReplicaAgent
```
