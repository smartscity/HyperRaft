# One request with no preceding business write

The user explicitly requests a new H/J report with only one business request,
removing the previous-business-batch explanation. Preserve all older reports.
This authorizes benchmark-only implementation, native correctness, one bounded
Actions matrix and bilingual reports on the existing test branch. No production
algorithm, persistence/wire/API, merge/release/deployment changes.

## Objects and patterns

| Owner | Responsibility | Pattern decision |
|---|---|---|
| Existing H/J account target adapters | Project existing public replica/log/apply views into immutable readiness facts | Reuse Adapter; no new protocol state or cross-thread private collection reads |
| SingleWriteReadiness | Require three converged log/commit/apply positions, one stable leader and zero business history for a continuous pre-request interval | Value Object and bounded polling gate; no State hierarchy needed for a finite precondition |
| NormalSingleWriteCase | Open a fresh fleet, establish baseline, issue exactly one request, verify all replicas and close | Reuse factory, finite driver and lifecycle; separate case instead of branches in load-testing runner |
| Offline single-request reducer/report | Validate request identity, preceding-work exclusion and complete timestamps; compare individual trials | Reuse existing stage correlation/interval adapters; no runtime diagnostics state |

Owning designs: Runtime/Replica and Replication/Leader. The internal benchmark
AccountComparisonTarget gains a read-only readiness projection; only its two
native adapters implement it. Production modules and their contracts stay intact.
Existing bounded JFR Interceptor/Observer probes are reused.

## Measurement contract

- Each sample is a fresh JVM, fresh three-replica fleet and new durable directories.
- No business warmup or preloading in any sample. Exactly one transfer, id=1,
  29-byte payload, one in-flight request, one expected log entry and one receipt
  per replica. This is the first business write, not warmed steady-state latency.
- Startup/selection is outside E2E. Before issuing, all three log/commit/applied
  positions match, business histories/calculation counters are empty, and leader
  identity/positions remain stable for 500 ms. A 20-second gate fails closed.
  Raft heartbeats remain enabled; record background work separately, never claim
  an entirely motionless cluster or suppress protocol traffic for a fast result.
- Diagnostic recording covers startup and the guard as well as the request, so
  the reducer can reject earlier non-business persistence crossing the request
  boundary. The measured request's own full storage/RPC/commit intervals replace
  the earlier report's clipped previous-flight intersections.
- Reuse original twelve measurement positions, make nested/parallel spans explicit,
  and show a same-request timestamped H/J flow plus both followers' full work.
  Missing JRaft equivalent internal markers remain UNKNOWN/N/A.
- Run three independent single-request trials per engine and profile: probe-free
  and deep diagnostic, 12 samples/12 measured business requests total. Alternate
  H/J order; retain every trial, failures and outliers. Report each request value;
  P99/P99.9 and capacity TPS are N/A. Trial 1 is the predeclared illustrated pair.
- First-write class loading/JIT and diagnostic overhead remain in observed latency.
  Do not call changes relative to prior multi-request runs an optimization gain.

## Budget and validation

Expected measurement 2–5 minutes; hard matrix bound 600 seconds, each JVM 90 seconds,
workflow 45 minutes including compilation/native checks. No automatic timed retry.
Before timing: readiness invariant tests, real native H/J one-request fixtures,
complete offline correlation and existing Python regression suite. Inherit full
production correctness from successful 42446672268 only after checking exact source
and unchanged production modules/build configuration; execute fresh benchmark tests
and native cases appropriate to the new adapters and driver. Keep native files,
JFR/JSONL, exact commands, environment/source/binary receipts and SHA-256 manifests.
Render/inspect bilingual figures and verify old reports unchanged before committing.

## Implementation review and local qualification

Production diff: none. The two benchmark adapters expose native read-only views;
the readiness gate owns no protocol state, queue, executor or background thread.
The finite case owns fleet/recording close; export and close failures prevent PASS.
Factory/Adapter, immutable facts and existing Observer probes are sufficient; a
new runtime Strategy or State hierarchy would add no useful behavior here.

Java 21 local `:hyperraft-benchmark:singleWriteTest :hyperraft-benchmark:installDist`
passed: 3 tests (2 real native H/J cases, 1 readiness invariant test), 0 failures,
0 skips. These fixtures share a test JVM and are correctness evidence only.
Both complete raw timelines passed the offline single-request reducer.
Python regression suite: 127 tests passed. Full clean build and full production
gate suite were NOT RUN locally for this benchmark-only change; the workflow
checks inherited production evidence against an unchanged production source diff.

```sh
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:singleWriteTest :hyperraft-benchmark:installDist --no-daemon --console=plain
java -Xms1g -Xmx1g --add-exports=java.base/jdk.internal.misc=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED \
  -Dbenchmark.alignJraft=true -Dbenchmark.replication.requests=1 -Dhyperraft.benchmark.accountHistory=SHARED \
  -cp 'hyperraft-benchmark/build/install/hyperraft-benchmark/lib/*' \
  io.hyperraft.benchmark.NormalSingleWriteCase HYPERRAFT /tmp/single-h-report /tmp/single-h-data
```

Change HYPERRAFT to JRAFT and use fresh paths for a separate native competitor
process. The Actions runner additionally persists all commands, binary hashes,
source, native settings, bounded scheduling and probe controls; its script is
orchestration of this same direct Java entrypoint, not a different workload.

## Explicit corrective execution, revision 2

Run 42456413770 preserved six probe-free samples and one diagnostic sample,
then failed final-state qualification: the diagnostic follower already had
log=commit=apply=2 and its business receipt, but pendingApply had not cleared
when the final view was captured. No timing comparison was accepted for that
incomplete matrix. Artifact 13608355122 SHA-256:
`82653054d854659e747afc1696963f83598f8801c2c888a62ea4d7e937e121d5`.

Revision 2 adds a bounded post-result wait for native Apply task finalization,
outside the already captured request timestamps. It retains the strict replica,
term, leader and single-index checks and does not modify the measured path.
A deterministic regression covers delayed finalization, term change and timeout.
One explicit replacement matrix follows this correction; no automatic retry loop
or selection by favorable timing, and no pooling across the two runners.

## Final measured evidence

Corrected run [42456870113](https://github.com/smartscity/HyperRaft/actions/runs/42456870113)
at `5cceb5653b446a96eac6b451aebba746727639b5` completed all 12 samples in
124.460 seconds; fresh 4 Java tests, 127 Python tests, build and independent
qualification passed. The downloaded ZIP hash matched GitHub and local reduction
matched the Actions analysis exactly. Production and benchmark Java remain at
that measured source; subsequent changes are report/evidence files only.

The [bilingual report](../benchmark/analysis/2026-11-08-single-write/README.md)
preserves every sample, all twelve positions, fourteen rendered figures, the failed
attempt and remaining unknowns. It distinguishes offer-entry→drain-exit from pure
queue waiting, and preparation before storage enqueue from waiting after enqueue.
No production performance improvement or universal root-cause conclusion is claimed.
