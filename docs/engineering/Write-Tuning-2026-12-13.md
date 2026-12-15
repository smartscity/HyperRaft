# Write scheduling and idle polling

## Scope and pre-change review

Base `cc64a96`. The [previous trial](Write-Pipeline-2026-12-13.md) improved
pooled throughput but missed preloaded P99. Keep its pipeline as the control.
Check both histories against JRaft and the control. Compare throughput,
mean, P99, CPU per completed request and the cost of separate publications.
Preserve all negative observations. No release or default change.

The pre-change structural screen covered 681 tracked production Java files.
The screen found no infrastructure imports in Core or Consensus. Counts of
pattern matches identify review targets, not confirmed defects.

| Priority and audit categories | Risk and disposition |
| --- | --- |
| P0 B G K M | Reuse the current membership and epoch, durable local bound and sent ranges. No vote from a failed send, learner or timer. Keep transfer of mailbox ownership atomic with control arbitration. Settle every accepted operation once on success, failure and stop. |
| P1 A D E N O | Keep scheduling state out of ReplicaRuntime, ReplicaInbox and LeaderReplicationFlow. Choose pacing at assembly. Dispatchers retain their existing work limits, queues and lifecycle. |
| P1 C F H L | Keep term, range and RPC validation at the existing owners. Sample properties at construction. Transport has no dependency on Runtime. Retain typed failures. |
| P2 I J P | Keep measurement in the existing harness and separate JFR samples. No new metrics in consensus, public API, wire change, storage format or executor. |

## Pattern opportunities

| Problem | Candidate pattern | Decision and ownership |
| --- | --- | --- |
| Credit after local durability | Strategy | Select fixed or adaptive credit in ReplicaAssembler. The dispatcher alone advances its bounded clock. Peer windows report evidence. Only the existing quorum algorithm may commit. |
| Commit and a ready successor | Policy object | AppendMailbox owns fill, age, byte and term checks. Permit an already due batch at least three quarters full by entries or bytes only to carry an already qualified prefix. Keep lookahead and second-batch rules full-only. Never wait to improve fill. |
| Follower commit and data | Composite | Reuse FollowerAppendBatch for two contiguous requests and independently capped responses. No delayed ACK collection, deduplication or suppression. |
| Polling | Strategy and Adapter | Keep idle scheduling inside Aeron. Grant a producer wakeup under the peer admission lock. Back off only after empty polls. Retain ordinary busy, retry and connected client behavior. No native calls under the producer lock. |
| Assembly | Factory | Reuse ReplicaAssembler. Choose small package-private policies. No public Builder, new role State or cross-layer configuration API. |

A separate JFR profile of the baseline showed CPU consumption in the peer,
RPC and replica workers as well as the compiler and benchmark driver. Sampled
native force stacks include time in the kernel. They do not quantify CPU
attributable to a force. Test the idle lanes without changing the driver,
the connected client completion boundary, or the replica election tick.

## Validation plan

Use deterministic mailbox, admission, term, failure, retry and shutdown
tests, plus actual Aeron replication, typed client leader replacement,
local replay and the repository gates. Use the same fixed-work driver
and distribution for all measured variants. Keep the 128-request diagnostic
runs separate from uninstrumented comparisons. No automatic retry.

## Architecture and design pattern review

* The existing assembler supplies the same credit to replication and
  admission. The replication flow has a long constructor. It reports local
  offer attempts and resets credit on leadership change. It retains no
  new mutable scheduling state. A generic dependency wrapper would hide
  those lifetime relationships. The bounded peer window owns one optional
  offer future per current data attempt. There is no additional completion
  callback on the transport thread.
* The adaptive Strategy reuses effective membership quorum checks and is
  independent of commit eligibility. See the [credit design](Adaptive-Publication-Credit-2026-12-13.md).
  The existing inbox still arbitrates peer and control work. The sealing
  policy is a small value with no mutable state. Composition reuses the
  [follower batch](Follower-Publication-2026-12-13.md) and the original
  response limits. Neither path changes the accepted log prefix.
* The Aeron Adapter owns quiet polling. Peer wakeups and outbound admission
  share the same producer lock. The offer and its final completion remain
  with the native poller. During review the disconnected RPC sleep could
  span the minimum configured send timeout. The response queue now arms
  under its own admission lock and wakes on both response and close.
  A disconnected RPC subscription can incur
  additional first-request latency, and a quiet peer can notice remote
  traffic later. The replica dispatcher and its election interval are
  unchanged.
* No existing core class gained three mutable fields or a new lifecycle
  state. No dependency change, new protocol, storage migration, per-group
  worker or unbounded queue. No change to the fixed-work driver or the
  JRaft adapter.

## Sampling scope

Separate Java 21 Flight Recorder profiles used the same 4,096-entry preload
scenario as the comparison. The [extraction script](../benchmark/evidence/2026-12-13-polling/profile-summary.py.txt)
groups emitted CPU load samples by worker name and cross-checks the
observed poll loops against stack frames. The [pipeline profile](../benchmark/evidence/2026-12-13-polling/pipeline.json)
used a saved distribution from before the changes. Its JAR hashes are
recorded independently. This profiling interval includes JVM startup,
compilation, warmup, preloading, verification and teardown. It cannot
isolate a latency outlier or measure the CPU cost of a single transfer.
The timing comparison uses process counters only across the measured work.

Use the matching comparison runner's JVM flags and classpath for a normal
preloaded case with a fresh directory. Add this argument before the main
class for a separate profile. Keep the recording out of the timed results.

```sh
-XX:StartFlightRecording=filename=profile.jfr,settings=profile,dumponexit=true,jdk.ExecutionSample#period=2ms,jdk.ThreadCPULoad#period=200ms
```

Run the extractor with `JAVA_HOME` set and the case directory as its only
argument. It reads `profile.jfr`, `output/*/matrix.json` and an `args.json`
containing the input distribution's `jars` digest map.

The [tuned profile](../benchmark/evidence/2026-12-13-polling/tuned.json)
used the same 60 JAR digests as the revised timing runs. In the two
whole-process profiles the peer worker accounted for 12.47% and 6.96%
of summed CPU load samples. The RPC worker accounted for 13.35% and 2.93%.
The compiler share also changed, from 35.29% to 47.50%. The shares have
different denominators and include intervals with no client traffic.
They locate activity but cannot attribute the measured CPU delta.
Only the aggregate profiles and recording digests are retained here.

## Evidence and decision

* The [first trial](../benchmark/analysis/2026-12-13-adaptive-first/final-report.en.md)
  ([中文](../benchmark/analysis/2026-12-13-adaptive-first/final-report.zh-CN.md))
  lost empty-history throughput to its own fixed control. The [revised
  budget](Adaptive-Publication-Credit-2026-12-13.md#revision-after-the-first-trial)
  requires four on-time tail samples before contraction. Do not pool
  cases across the two builds.
* In the [revised comparison](../benchmark/analysis/2026-12-13-adaptive-ack/final-report.en.md)
  ([中文](../benchmark/analysis/2026-12-13-adaptive-ack/final-report.zh-CN.md)),
  combining all four options improved throughput, mean and P99 relative
  to the fixed V2 pipeline in four of four paired rounds. Against JRaft,
  the same combination led in three of four. The first empty-history round
  lost on all three. Only the first preloaded round met the half-mean
  stretch goal with no worse P99.
* Relative to the fixed pipeline, pooled CPU per transfer fell by about
  20% with empty history and 54% with preload. It still exceeded JRaft
  by about 117% and 10%. The empty-history P99.9 was 239 ms against
  JRaft's 221 ms. Preloaded throughput varied substantially. The second
  preloaded round achieved 555 transfers/s, well below the first round's
  874. Shared host effects remain unresolved.
* The revised empty-history Leader recorded 17 independent metadata
  forces over the two tuned runs and 24 under the fixed policy. With
  preload the counts were 19 and 16 respectively. The preloaded followers
  recorded 7 and 20 metadata forces respectively. These are counter deltas,
  not counts of timer expirations or batch joins. No individual contribution
  can be assigned to polling, pairing or partial successors from the bundled
  comparison. The ACK-only variant had worse pooled P99 than the fixed
  pipeline for both histories.
* Keep the options disabled by default. Validate under sustained load,
  separate hosts, client RPCs and real checkpoint pressure before any
  default change. None of those cases ran in this study.

### Reproduction

Use Java 21 and a fresh output directory from the repository root. The
revised production inputs, build scripts and harness have SHA-256
`9143f19fa9a419e7e75f9e960b8ad65570c0f6605a752a60394233461b8409b2`.
The runner checks the source, distribution, effective settings and
all issued receipts. Each invocation has a ten-minute cap and no retry.

```sh
runner=docs/benchmark/analysis/2026-12-13-adaptive-ack/evidence/empty/runner.py.txt
lib=hyperraft-benchmark/build/install/hyperraft-benchmark/lib
out=$(mktemp -d)
sha=$(python3 -B "$runner" --fingerprint)
./gradlew --no-daemon -PincludeBenchmark=true :hyperraft-benchmark:installDist
python3 -B "$runner" "$lib" "$out/empty" --built-from "$sha" --preflight
python3 -B "$runner" "$lib" "$out/empty" --built-from "$sha"
python3 -B "$runner" "$lib" "$out/history" --built-from "$sha" \
  --history 4096 --against "$out/empty"
```

## Final verification

The first clean build was interrupted during review to add the disconnected
RPC wakeup. The final Java 21 clean build ran all 99 tasks in 34 min 36 s.
The XML records 932 JUnit entries with 928 passes, no failures or errors
and four skips in the default suite. The enabled diagnostic suite expanded
those entry points to six passing cases. All 204 integration cases and
92 Python tests passed. The [gate inventory](../testing/gate-results.md)
matched all 131 active and 22 architecture gates with zero missing tests.

* `AdaptivePublicationCreditTest` covers incomplete offers, conflicts,
  Joint voting, renewal, abrupt and sustained latency changes, expiration
  and membership or epoch invalidation.
* `AppendMailboxTest`, `LeaderWritePipelineTest` and `FollowerAppendBatchTest`
  cover fill, original deadlines, term pinning, retained credits, separate
  acknowledgements, failed publication, replay and shutdown.
* `PeerPollIdleTest`, `AeronOfferDisciplineTest` and `RpcOutboundTest` cover
  wake-before-park, bounds, retry, response admission and stop.
* `JournalRecoveryAcceptanceTest` runs three Aeron servers and a typed
  client through election, restart, catch-up and local replay. The tuned
  variant participates explicitly. `NormalMatrixTest` exercises both
  storage formats with and without the combined options.
* Independent reconstruction checked both input digests, all 32,768
  timed receipts and 1,024 diagnostic traces across the two trials.
  The localized SVGs were rendered and checked. The Mermaid sources
  were checked against measured values without a separate render.

```sh
./gradlew --offline --no-daemon --console=plain --max-workers=1 clean build \
  -PincludeBenchmark=true :hyperraft-benchmark:normalStageTest --continue --info
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
```

These checks cover sampled failures and successful restart scenarios.
They do not prove protocol correctness or cover physical power loss.
