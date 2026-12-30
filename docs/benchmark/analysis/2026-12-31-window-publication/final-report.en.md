# Replication windows, network handoff and WAL grouping

## End-to-end outcomes and resources

Measured on 2026-12-31 at worktree HEAD and origin/main `2317276f`. Isolated candidate overlays the same installation. Three-batch writes require an experimental switch. 393,216 transfers in the three-block comparisons plus 65,536 build checks. Production version unknown.

One Linux machine, private loopback, three voter JVMs, two pinned logical CPUs, 3 GiB total, JDK 21.0.13.1, C1, 384 MiB heaps. Leader-local account driver, 29 bytes, 192 credits, 512 warmups, two consecutive 8,192-transfer windows. At most 32 entries per data RPC. No internal timers during scoring. Group 1 remeasures main and JRaft with two slots. Groups 2 and 3 rotate three arms at four slots, testing triple writes and early reservation separately. Three blocks per group, scored separately.

Throughput divides all requests by summed measured time. Nearest-rank latency in ms covers issue through callback. CPU in µs/tx sums all three processes within the windows, including synchronization at the window boundaries but excluding shutdown and final catch-up. Receipts and final histories are checked separately.

| Treatment | TPS | First | Second | Mean | P50 | P95 | P99 | P99.9 | CPU |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Group 1 · main | 8973.27 | 8255.20 | 9828.16 | 20.96 | 19.65 | 32.10 | 40.23 | 51.53 | 184.33 |
| Group 1 · JRaft | 9335.28 | 8116.71 | 10984.38 | 19.96 | 17.74 | 33.35 | 48.59 | 62.62 | 174.56 |
| Group 2 · main | 9577.07 | 8904.52 | 10359.50 | 19.58 | 18.43 | 30.44 | 38.63 | 52.83 | 171.10 |
| Group 2 · JRaft | 11855.61 | 9506.66 | 15746.27 | 15.40 | 12.93 | 29.76 | 45.14 | 57.28 | 160.12 |
| Group 2 · Triple write | 10197.77 | 9229.65 | 11392.77 | 18.37 | 17.21 | 29.03 | 38.77 | 49.60 | 163.78 |
| Group 3 · main | 9826.79 | 8803.34 | 11119.50 | 19.09 | 17.99 | 30.40 | 38.51 | 51.57 | 166.63 |
| Group 3 · JRaft | 11952.76 | 9515.23 | 16069.25 | 15.28 | 12.97 | 30.76 | 44.54 | 54.77 | 157.67 |
| Group 3 · Reserve first | 10570.66 | 9482.69 | 11940.63 | 17.77 | 16.44 | 28.25 | 38.84 | 45.17 | 160.93 |

| Group | Delta | TPS | Sustained TPS | Mean | P99 | P99.9 | CPU |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | main − JRaft | -362.01 (-3.88%) | -1156.22 (-10.53%) | +1.00 (+5.01%) | -8.37 (-17.22%) | -11.09 (-17.71%) | +9.77 (+5.59%) |

| Group | Delta | TPS | Sustained TPS | Mean | P99 | P99.9 | CPU |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 2 | main − JRaft | -2278.54 (-19.22%) | -5386.77 (-34.21%) | +4.18 (+27.14%) | -6.52 (-14.43%) | -4.45 (-7.76%) | +10.99 (+6.86%) |
| 2 | Triple write − main | +620.70 (+6.48%) | +1033.28 (+9.97%) | -1.21 (-6.18%) | +0.14 (+0.37%) | -3.23 (-6.12%) | -7.32 (-4.28%) |
| 2 | Triple write − JRaft | -1657.84 (-13.98%) | -4353.49 (-27.65%) | +2.97 (+19.28%) | -6.37 (-14.12%) | -7.68 (-13.40%) | +3.66 (+2.29%) |

| Group | Delta | TPS | Sustained TPS | Mean | P99 | P99.9 | CPU |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 3 | main − JRaft | -2125.97 (-17.79%) | -4949.75 (-30.80%) | +3.81 (+24.91%) | -6.03 (-13.53%) | -3.20 (-5.85%) | +8.95 (+5.68%) |
| 3 | Reserve first − main | +743.87 (+7.57%) | +821.13 (+7.38%) | -1.32 (-6.90%) | +0.33 (+0.86%) | -6.39 (-12.40%) | -5.70 (-3.42%) |
| 3 | Reserve first − JRaft | -1382.10 (-11.56%) | -4128.61 (-25.69%) | +2.49 (+16.29%) | -5.69 (-12.79%) | -9.60 (-17.52%) | +3.26 (+2.06%) |

JRaft sustained 16,069.25 TPS at four slots. Twice that is 32,138.49 TPS. The candidate achieved 0.743×. Even at full utilization two CPUs allow 62.23 µs per command. The measured 134.28 µs needs a 53.7% cut. A serial WAL can spend at most 2.987 ms per 96 commands, including gaps and separate commits. This is a conditional budget.

Only the common benchmark entry and replication policy add four-slot alignment. Account, preload, times and receipts are unchanged. JRaft 1.4.1 getNextSendIndex permits sending at equality, so native limits 1 and 3 correspond to two and four slots. HyperRaft uses 2 and 4 with 48 KiB per slot. JRaft checks a 48 KiB body threshold before adding an entry. These are source-derived ceilings. Occupancy parity remains unmeasured. The two-slot hot refill policy does not operate at four. Use only each group’s own main for treatment effects.

[Policy](evidence/BenchmarkReplicationPolicy.java.txt) · [JAR](evidence/policy.json) · [Entry](evidence/NormalProcessCase.java.txt) · [Blocks 2](evidence/run2.sh) · [Blocks 3](evidence/run3.sh)

JRaft 1.4.1 used synchronous RocksDB, syncMeta, pipelining and Apply batches up to 32 with the same account driver and matched windows in each group. syncMeta protects terms and votes. The JRaft ballot box can advance an in-memory commit index. HyperRaft requires local durability, a durable majority in the current term, durable commit and ordered Apply. Account histories and receipts were checked on both. Internal durability barriers are not proven identical. Three physical hosts, power failure and long soak were not tested.

[JRaft](evidence/JraftProcessVoter.java.txt) · [HyperRaft](evidence/HyperRaftProcessVoter.java.txt) · [Run](evidence/run1.sh) · [Config](evidence/retained.txt)

Require three full wins and pooled gain above both 2% and the observed main range divided by its mean. Win all three sustained windows. Reject any increase above 3% in P99, P99.9 or CPU. This predeclared engineering screen has no statistical confidence interpretation. Passing requires further correctness gates before integration.

| Candidate | Wins | Sustained wins | Span | TPS | Second | CPU | P99 | P99.9 | Tests | Decision |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Triple write | 3/3 | 2/3 | 6.21% | +6.48% | +9.97% | -4.28% | +0.37% | -6.12% | 258 | Reject |
| Reserve first | 3/3 | 3/3 | 2.29% | +7.57% | +7.38% | -3.42% | +0.86% | -12.40% | 163 | Opt-in |

Each intervention has its own main and JRaft controls. Evaluate the complete and sustained windows separately.

The diagram shows success dependencies. Transmission can overlap local writes. No command can succeed after local force fails, even if a peer already replied.

![Dependencies](dependencies.en.svg)

[Mermaid](dependencies.en.mmd)

Scoring times the complete engine path. Each resource below contributes to end-to-end time. The three columns cover exclusive mean, P99 and P99.9. All absolute and relative gaps are UNKNOWN. JVM pauses, scheduling and concurrent load can affect the tails. No percentile identifies the cause.

| Work | Stages | main | Candidate | JRaft |
| --- | ---: | ---: | ---: | ---: |
| Admission and memory | 1 | UNKNOWN | UNKNOWN | UNKNOWN |
| Task queue | 6 | UNKNOWN | UNKNOWN | UNKNOWN |
| Leader log force | 7 | UNKNOWN | UNKNOWN | UNKNOWN |
| Network and follower persistence | 8 | UNKNOWN | UNKNOWN | UNKNOWN |
| Majority eligibility | 9 | UNKNOWN | UNKNOWN | UNKNOWN |
| Commit record | 10–11 | UNKNOWN | UNKNOWN | N/A |
| Ordered Apply | 2, 12 | UNKNOWN | UNKNOWN | UNKNOWN |
| Business and install | 3–4 | UNKNOWN | UNKNOWN | UNKNOWN |
| Observed result | 5 | UNKNOWN | UNKNOWN | UNKNOWN |

### Driver observation and replenishment after callback

Scoring excludes internal engine timers. The common external driver records callback and result observation times. The table covers the latter part of stage 5 in µs, outside individual issue-to-callback latency. It measures callback to observed receipt, then observation to reuse of a credit. Credits are fungible. Pair by return and reissue order, excluding the initial 192 issues and the last 192 returns per window for the second interval. This does not identify a unique triggering request.

| Treatment | Observe mean | P99 | P99.9 | Refill mean | P99 | P99.9 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Group 1 · main | 84.14 | 581.28 | 1599.35 | 76.42 | 797.99 | 2616.11 |
| Group 1 · JRaft | 269.42 | 2058.38 | 4119.43 | 91.12 | 1126.14 | 2710.19 |
| Group 2 · main | 103.74 | 1009.53 | 2208.54 | 96.68 | 1208.73 | 2378.13 |
| Group 2 · JRaft | 462.49 | 3125.68 | 4651.86 | 180.93 | 1754.46 | 18725.86 |
| Group 2 · Triple write | 106.62 | 927.88 | 2539.06 | 94.62 | 1160.09 | 2412.16 |
| Group 3 · main | 95.53 | 822.19 | 2343.36 | 92.77 | 1037.61 | 4124.11 |
| Group 3 · JRaft | 508.88 | 3724.96 | 12402.93 | 154.66 | 1578.00 | 13925.02 |
| Group 3 · Reserve first | 103.23 | 879.46 | 2161.60 | 91.57 | 1127.23 | 2317.18 |

Each treatment has 49,152 observation and 48,000 replenishment intervals. These overlap across requests. One credit interval cannot be treated as serial cost per write. See [sorted differences](evidence/observations.txt) and [extraction](evidence/feedback.py). Rows contain run, window, interval (1 observation, 2 refill) and successive differences of the sorted nanoseconds.

Compare only with the main control in each group. See the [driver](evidence/FixedAccountDriver.java.txt), [process entry](evidence/NormalProcessCase.java.txt) and [class fingerprints](evidence/aligned.sha256).

### Three-process costs

The same windows include process CPU, allocations, bytes sent to write calls, Linux write accounting and garbage collection time. CPU uses µs/tx and bytes use B/tx. The last column sums GC milliseconds across the three processes and six windows. These counters include window coordination. Write calls can include non-file traffic. Accounted writes are not device traffic. Neither measures forces or identifies single-request stalls.

| Treatment | Leader CPU | Both followers CPU | Allocated | Write calls | Accounted writes | Total GC |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Group 1 · main | 87.69 | 96.64 | 16160.04 | 676.62 | 1147.25 | 209.00 |
| Group 1 · JRaft | 85.25 | 89.31 | 15663.91 | 243.23 | 525.67 | 258.00 |
| Group 2 · main | 79.14 | 91.96 | 15593.44 | 636.00 | 1067.25 | 178.00 |
| Group 2 · JRaft | 76.90 | 83.21 | 16099.52 | 255.91 | 398.75 | 376.00 |
| Group 2 · Triple write | 75.07 | 88.70 | 15573.66 | 625.47 | 1046.08 | 218.00 |
| Group 3 · main | 77.31 | 89.31 | 15558.18 | 631.32 | 1057.92 | 225.00 |
| Group 3 · JRaft | 75.48 | 82.19 | 16159.07 | 256.86 | 397.08 | 396.00 |
| Group 3 · Reserve first | 74.46 | 86.47 | 15501.42 | 618.00 | 1030.25 | 162.00 |

[Resource counters](evidence/resources.json) are ordered by window, leader first then the two followers.

Require two preflight checks five seconds apart with 10-second Linux pressure stall readings below 3% for CPU and 1% for I/O, plus one-minute load below 2.5. An additional JVM or a build vetoes launch. Admission checks cannot exclude interference during a measurement.

### Sustained CPU budget

| Group | Driver | Apply | Dispatch | Peer | Writer | Compiler | VM | Process total |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 · main | 22.68 | 29.53 | 24.71 | 29.65 | 16.99 | 26.79 | 3.22 | 157.06 |
| 2 · main | 20.98 | 30.21 | 21.38 | 26.60 | 15.97 | 25.19 | 2.99 | 146.08 |
| 2 · Triple write | 19.56 | 30.09 | 19.07 | 24.79 | 15.20 | 24.33 | 3.21 | 137.53 |
| 3 · main | 20.50 | 28.88 | 20.55 | 25.76 | 15.39 | 24.11 | 2.11 | 138.75 |
| 3 · Reserve first | 18.55 | 29.51 | 18.56 | 24.27 | 14.81 | 24.69 | 0.70 | 134.28 |

µs/command. Thread deltas cover matching live threads at both boundaries. Process totals are independently sampled, including coordination. JRaft thread roles differ, so individual categories are not directly comparable.

[Threads](evidence/threads.json) · [Attribution](evidence/cpu.py) · [Cost](evidence/cost.py)

![Sustained rates](rates.en.svg)

[Mermaid](rates.en.mmd)

### Two-CPU budget and sampling boundaries

| Arm | Second TPS | 2× target | Budget | Process | Adjusted | Network, dispatch, writer | Apply, driver, compiler | Extra ms | 96 entries ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 · main | 9828.16 | 21968.77 | 91.04 | 157.06 | 140.03 | 71.35 | 79.00 | 13.26 | 4.37 |
| 2 · main | 10359.50 | 31492.54 | 63.51 | 146.08 | 132.71 | 63.95 | 76.38 | 8.25 | 3.05 |
| 2 · Triple write | 11392.77 | 31492.54 | 63.51 | 137.53 | 122.41 | 59.06 | 73.98 | 10.65 | 3.05 |
| 3 · main | 11119.50 | 32138.49 | 62.23 | 138.75 | 126.07 | 61.70 | 73.49 | 7.32 | 2.99 |
| 3 · Reserve first | 11940.63 | 32138.49 | 62.23 | 134.28 | 118.92 | 57.65 | 72.75 | 10.96 | 2.99 |

Target is twice the sustained JRaft rate within each group. The budget is two million divided by target TPS in µs/command. Extra time is the mean excess of each process sample over the driver window. The sensitivity check removes two busy CPUs for every excess interval, counting overlaps repeatedly, then another 20 ms per process per window. The last column is the allowed serial cycle per 96 commands. Thread totals identify areas to investigate. They are not guaranteed savings.

[Calculation](evidence/limit.py) · [Counters](evidence/resources.json)

## Twelve write positions and validation boundaries

Request order is 1 → 9 → 12 → 3 → 4 → 5. Position 2 includes 9 and 12. Stages 6–8 and 10–11 overlap 9 and 12 respectively. Independent means, tails and engine differences below are UNKNOWN without internal probes. Never add overlapping spans. Separate durable commit records are N/A for native JRaft.

| Stage | Boundary | Condition |
| --- | ---: | ---: |
| 1 | Ingress and queues | Preserve FIFO, byte and term checks |
| 2 | Admission to execution | Match the same index across rollback |
| 3 | Business computation | No repeated debit |
| 4 | State install | Compare all histories in log order |
| 5 | Result and refill | Require actual receipts before refill |
| 6 | Storage queue | Separate writer work and wakeups |
| 7 | Log sync | Verify bytes and recovery, retain force |
| 8 | Network to effective ACK | Keep independent ACKs and slow-peer isolation |
| 9 | Quorum | Require local durability and current-term majority |
| 10 | Commit wait | Use standalone fallback without an eligible batch |
| 11 | Commit sync | Never publish failed persistence |
| 12 | Commit to Apply | Keep read barriers and ordered execution |

Stage dependencies cannot establish the exclusive cost of individual calls. Unchanged steps are constraints only.

**1 · Ingress and queues**  Requests need mailbox credits. Match enqueue to paired drain and check lock time for the second prefix. The trial changes transfer and sync coverage of full batches. The diagnostic cannot isolate a cross-engine contribution.

**2 · Admission to execution**  An admitted request waits for quorum and execution. Correlate both spans by term and index. No isolated intervention.

**3 · Business computation**  A committed command enters account logic. Separate deduplication hits from calculation and verify balances. No isolated intervention.

**4 · State install**  Install computed state in order. Track install time and lagging Apply positions separately. No isolated intervention.

**5 · Result and refill**  The driver replenishes only on actual completion. Match publication to observation on the same call. No isolated intervention.

**6 · Storage queue**  Queued storage work requires a worker. Separate occupancy, scheduling and execution to detect redundant wakeups. The trial changes transfer and sync coverage of full batches. The diagnostic cannot isolate a cross-engine contribution.

**7 · Log sync**  Data needs encoding and force. Separate encoding from device wait for the same entries per force. The trial changes transfer and sync coverage of full batches. The diagnostic cannot isolate a cross-engine contribution.

**8 · Network to effective ACK**  Durable replies still cross the network and protocol worker. Trace send, receive, force and valid reply by sequence. The trial changes transfer and sync coverage of full batches. The diagnostic cannot isolate a cross-engine contribution.

**9 · Quorum**  The leader needs both local durability and a current-term majority. Mark which predicate became true last. No isolated intervention.

**10 · Commit wait**  A qualified prefix waits for persistence. Compare qualification to the next batch freeze and retain standalone force. The trial changes transfer and sync coverage of full batches. The diagnostic cannot isolate a cross-engine contribution.

**11 · Commit sync**  Publishing commit progress requires a successful force. Count independent and combined writes, then verify failure recovery. The trial changes transfer and sync coverage of full batches. The diagnostic cannot isolate a cross-engine contribution.

**12 · Commit to Apply**  A durable prefix must reach the state machine. Compare start indices with published progress to exclude reordering. No isolated intervention.

## Separate WAL and bidirectional media diagnostics

Five additional four-slot diagnostics are excluded from scores. For main and triple writes, the driver overwrote the leader network field during WAL diagnostics. Collect one additional scheduling trace per arm. The reserve-first sample includes both. It spans the end of warmup through catch-up. Counts cover ordinary journal frame syncs and exclude rollover, installation and directory work. Voter 0 is the leader here. Standalone means a frame without new entries. Coverage divides entries by all ordinary frames on that voter. Force duration is elapsed wall time in the sync call.

| Run | Voter | Frames | Standalone | 32 | 64 | 96 | Entries/frame | Force ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| main | 0 | 334 | 8 | 141 | 183 | 0 | 48.67 | 2.717 |
| main | 1 | 352 | 2 | 189 | 159 | 0 | 46.18 | 2.903 |
| main | 2 | 343 | 4 | 167 | 170 | 0 | 47.39 | 2.861 |
| Triple write | 0 | 328 | 20 | 151 | 101 | 51 | 49.56 | 2.816 |
| Triple write | 1 | 335 | 2 | 192 | 93 | 43 | 48.62 | 2.889 |
| Triple write | 2 | 333 | 2 | 183 | 107 | 36 | 48.82 | 2.869 |
| Reserve first | 0 | 330 | 21 | 159 | 94 | 53 | 49.16 | 3.061 |
| Reserve first | 1 | 328 | 2 | 176 | 111 | 36 | 49.46 | 3.079 |
| Reserve first | 2 | 326 | 2 | 181 | 94 | 46 | 49.87 | 3.002 |

| Run | Voter | Turns | Idle | Idle media ms | Fragments | Messages | Unsettled | Abort |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| main | 0 | 6695 | 4981 | 59.97 | 1047 | 1047 | 0 | 0 |
| main | 1 | 6203 | 4963 | 49.03 | 521 | 521 | 0 | 0 |
| main | 2 | 6166 | 4923 | 49.03 | 522 | 522 | 0 | 0 |
| Triple write | 0 | 6517 | 4810 | 54.76 | 1040 | 1040 | 0 | 0 |
| Triple write | 1 | 5924 | 4707 | 46.30 | 520 | 520 | 0 | 0 |
| Triple write | 2 | 5890 | 4690 | 43.81 | 520 | 520 | 0 | 0 |
| Reserve first | 0 | 6440 | 4658 | 50.13 | 1039 | 1039 | 0 | 0 |
| Reserve first | 1 | 5760 | 4561 | 45.87 | 520 | 520 | 0 | 0 |
| Reserve first | 2 | 5670 | 4470 | 44.03 | 519 | 519 | 0 | 0 |

An idle turn reports no native progress, fragments or outbound attempts. Media time includes preemption. It does not measure CPU savings. Fragments use controlled poll counts and messages use assembly callbacks. Unsettled counts attempts minus completions. Timers and retransmissions still require service.

[Main](evidence/trace_baseline.json) · [Triple](evidence/trace_v01.json) · [Reserve](evidence/trace_v02.json) · [Scheduling](evidence/capture.py) · [Combined](evidence/jointcounter.py) · [Instrumentation](evidence/pressure.py) · [Replay](evidence/verify_counts.py)

### Available ranges at dispatch

| Arm | 32 | 64 | 96 | Priority → 32 | Plan → 64 | No targets | One | Two | Accepted | Deferred |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| main | 133 | 189 | 0 | 38 | 16 | 34 | 77 | 213 | 1036 | 41 |
| Triple write | 141 | 96 | 59 | 55 | 27 | 85 | 81 | 134 | 1036 | 86 |
| Reserve first | 159 | 95 | 54 | 13 | 8 | 58 | 128 | 125 | 1035 | 45 |

The first columns count ordinary leader append sizes. Raw samples retain the other sizes. Priority counts 32-entry submissions with at least 96 visible commands and priority inbox work. Plan counts 64-entry submissions with 96 available, no priority or cold-read barrier and an earlier offer plan, possibly empty. Targets count new head offers at dispatch, excluding earlier offers and catch-up. Accepted includes correlated successes deferred for local durability. Deferred replies cannot qualify a majority yet. Dispatch and frame counters have different boundaries.

[Main](evidence/ledger_baseline.json) · [Triple](evidence/ledger_v01.json) · [Reserve](evidence/ledger_v02.json)

The second intervention reserves both suffixes while the first range is still unsent. The mailbox transfers them together only if both are whole, fit the byte bounds and match the pinned term. Misses retain the original path. Control, snapshot and read barriers take priority. Each outbound request checks the actual predecessor and available credit. Followers reply at independent indices only after durability. No additional timer or worker is created. Shutdown and rejection must settle all admissions.

## Evidence and review

Verified the local installation against the Linux distribution for 2317276f. 55 jars were identical and all members matched in the other five. The common harness overrides the entry point and observations. Each candidate overlays only changed classes. Persistent format, wire encoding, terms, log sync, state machine and account validation are preserved.

[Leader](evidence/FlightLeaderTest.java.txt) · [Follower](evidence/FlightFollowerTest.java.txt) · [Reservation](evidence/WindowReservationTest.java.txt) · [Local reservation checks](evidence/additional.sh)

[Plan](evidence/design.md) · [Source](evidence/inputs.json) · [Distribution](evidence/distribution.sha256) · [Harness](evidence/aligned.sha256) · [Checks](evidence/local.json) · [Isolation](evidence/guard.json)

[Triple write](evidence/v01/change.patch) · [Selectors](evidence/v01/selected.cases) · [Linux](evidence/group2.json)

[Reserve first](evidence/v02/change.patch) · [Selectors](evidence/v02/selected.cases) · [Linux](evidence/group3.json)

Used JDK 21, javac --release 21 and the same dependencies. Fourteen new local checks cover early third-flight success followed by local metadata failure, reordered, duplicate and excessive claims, partial batches, recovery, commit bounds and independent replies. Linux coverage includes elections, partition recovery, snapshots, linearizable histories, idempotency, group isolation and Apply order. PairedAcknowledgementTest, LeaderLookaheadTest and LeaderWritePipelineTest use their own original options and do not establish new-path coverage. Full CI, three physical hosts and power loss were not run.

[Local](evidence/focused.sh) · [Linux](evidence/match.sh) · [Compilation](evidence/compile.sh) · [Hashes](evidence/manifest.json)

### Build comparison and replay

Gradle offline incremental install and both runtime architecture classes passed on the reserve-first sources, with five checks. All members in 59 jars matched the Linux reserve-first distribution. The separate runtime compilation used javac -parameters. Raw bytes differed in 29 classes. Removing that option reproduced all 31 compiled classes byte for byte against Gradle. javap instructions, fields, constants and descriptors match after normalizing whitespace and constant pool indices. The two original jars still differ.

[Build](evidence/gradle.json) · [Class verification](evidence/bytecode.py) · [Archive verification](evidence/compare.py)

Run the following from the report directory. Every scored cell is retained. Unchanged follower and window tests are not rerun in the second trial. Overlapping test names are not additional unique cases.

~~~sh
python3 -B evidence/public_replay.py
python3 -B evidence/verify_counts.py
python3 -B evidence/limit.py
~~~

## Tail check with the Gradle runtime

Two extra four-slot pairs in opposite order, 65,536 transfers. The Gradle runtime jar plus the other 59 checked jars face main on the same host. These are separate from three-block scores. Each setting has 32,768 observations and 32,000 replenishment intervals.

| Treatment | TPS | First | Second | Mean | P50 | P95 | P99 | P99.9 | CPU |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| main 1 | 9198.09 | 8984.80 | 9421.75 | 20.45 | 18.84 | 34.66 | 41.55 | 46.72 | 171.51 |
| Gradle 1 | 10674.99 | 9498.37 | 12184.32 | 17.64 | 16.59 | 26.97 | 33.88 | 41.54 | 163.57 |
| Gradle 2 | 10936.69 | 9852.67 | 12288.73 | 17.19 | 16.64 | 25.48 | 30.90 | 49.58 | 157.47 |
| main 2 | 10174.58 | 9330.04 | 11187.24 | 18.41 | 17.09 | 29.35 | 37.65 | 39.97 | 166.02 |
| main | 9661.73 | 9154.16 | 10228.88 | 19.43 | 18.04 | 31.45 | 38.84 | 45.86 | 168.76 |
| Gradle | 10804.25 | 9672.28 | 12236.31 | 17.41 | 16.63 | 26.25 | 32.40 | 41.80 | 160.52 |

[Data](evidence/group4.json) · [Script](evidence/confirm.sh) · [Checks](evidence/confirm.py) · [Runtime](evidence/grade.sha256)

| main | 1 | 2 | 3 | 4 | 5 | 6 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Driver µs | 95.33 | 676.28 | 1633.36 | 87.51 | 941.08 | 2851.39 |
| CPU, allocation, writes, GC | 77.82 | 90.94 | 15547.43 | 629.97 | 1055.12 | 141.00 |

| Gradle | 1 | 2 | 3 | 4 | 5 | 6 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Driver µs | 107.33 | 929.57 | 4629.99 | 84.70 | 858.39 | 1951.73 |
| CPU, allocation, writes, GC | 74.46 | 86.06 | 15456.45 | 619.04 | 1032.62 | 125.00 |

The two rows follow the earlier driver and process table columns. An initial copy during temporary-directory cleanup for the last candidate in group 3 was incomplete and excluded. Analysis uses the complete, hash-verified copy collected after exit.

The Gradle test entry ran 17 invocations, including the 14 focused scenarios and three fallbacks covering disabled, two slots and partial input. Two parameterized methods share display labels. XML class and occurrence order are preserved rather than deduplicating labels.

[Gradle test record](evidence/accept.json)

### First decision

All three complete runs beat main. Only two sustained windows won. Keep the narrow miss of 11,028.66 versus 11,030.46 TPS in block two. In block three, main dropped to 9,541.35 sustained TPS, amplifying the pooled difference. The candidate also raised P99.9 from 42.05 to 51.20 ms in that block. Promotion is blocked.

### Early reservation outcome and limits

The four-slot reserve-first arm beat its matched main on both full and second windows in all three blocks. Block three increased P99 from 37.54 to 40.59 ms. Pooled P99 increased 0.86% and P99.9 fell 12.40%. Reported percentiles cover all measured transfers.

Observations with at least 96 commands and priority work ending in a single batch fell from 55 to 13. Those with an earlier plan ending in a pair fell from 27 to 8. Queue states depend on execution. Of 159 single-batch dispatches under early reservation, 135 did not have two ranges visible at entry. The three voters recorded 984 ordinary WAL frames versus 1,029 on main. Standalone leader commits increased from 8 to 21. Independent commits remain unresolved.

CPU cost remains above the twofold budget even in the sensitivity check. Received fragments and assembled messages had equal counts. We observed no unsettled attempts or receive aborts. The measurements cannot attribute the remaining gap to fragmentation. The next falsifiable step is to trace applied indices through account execution and credit replenishment, measuring whether batched business validation and result installation reduce actual shortages without changing the driver, load or semantics.

The design uses the immutable publication and atomic mailbox transfer with existing workers and queues. Four independent credits per peer add 192 KiB of configured capacity across two peers relative to two slots. There is no new message, persistent layout, public interface or thread. Remove the experimental option and restart to revert. Results apply only to the measured experimental configuration.

### Integration decision

Limit adoption to the opt-in four-slot policy. Both additional Gradle pairs improved full and sustained throughput. Pooled P99 fell from 38.84 to 32.40 ms and P99.9 from 45.86 to 41.80 ms. Individual tails still varied, with a second-pair P99.9 of 49.58 against 39.97 ms. The first trial missed a sustained window and survives only as evidence. The second met the predeclared main screen. Defaults remain unchanged. Sustained throughput trailed matched JRaft by 25.69%, short of the twofold target.

## Block scores and replay

### Group 1 · [JSON](evidence/group1.json)

| Treatment | TPS | First | Second | Mean | P50 | P95 | P99 | P99.9 | CPU |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Block 1 · main | 8950.28 | 8135.42 | 9946.55 | 20.97 | 19.50 | 33.65 | 41.53 | 47.40 | 184.94 |
| Block 1 · JRaft | 9495.47 | 8364.28 | 10980.47 | 19.60 | 17.67 | 32.06 | 58.50 | 65.78 | 166.63 |
| Block 2 · JRaft | 9142.21 | 7967.70 | 10722.84 | 20.40 | 18.19 | 33.61 | 43.02 | 46.11 | 180.66 |
| Block 2 · main | 8966.13 | 8217.12 | 9865.38 | 20.96 | 19.78 | 31.08 | 43.20 | 52.68 | 186.16 |
| Block 3 · main | 9003.57 | 8418.17 | 9676.48 | 20.94 | 19.75 | 31.06 | 37.71 | 47.65 | 181.88 |
| Block 3 · JRaft | 9375.13 | 8029.22 | 11263.12 | 19.88 | 17.42 | 35.01 | 49.28 | 60.69 | 176.39 |

### Group 2 · [JSON](evidence/group2.json)

| Treatment | TPS | First | Second | Mean | P50 | P95 | P99 | P99.9 | CPU |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Block 1 · JRaft | 11836.47 | 9493.33 | 15715.30 | 15.46 | 12.63 | 30.29 | 45.45 | 65.17 | 161.13 |
| Block 1 · Triple write | 10345.21 | 9212.71 | 11795.18 | 18.11 | 17.13 | 28.47 | 34.46 | 43.70 | 162.35 |
| Block 1 · main | 9665.53 | 8865.52 | 10624.25 | 19.34 | 18.24 | 29.51 | 40.21 | 60.30 | 171.51 |
| Block 2 · main | 9840.33 | 8882.01 | 11030.46 | 19.11 | 17.83 | 30.90 | 38.17 | 53.04 | 169.68 |
| Block 2 · JRaft | 12000.11 | 9607.01 | 15980.94 | 15.13 | 12.76 | 28.21 | 50.47 | 57.28 | 158.08 |
| Block 2 · Triple write | 10043.76 | 9220.35 | 11028.66 | 18.64 | 17.25 | 29.64 | 38.35 | 41.92 | 165.41 |
| Block 3 · Triple write | 10208.80 | 9256.02 | 11380.25 | 18.35 | 17.35 | 27.76 | 41.87 | 51.20 | 163.57 |
| Block 3 · main | 9245.11 | 8966.71 | 9541.35 | 20.30 | 19.39 | 30.74 | 37.05 | 42.05 | 172.12 |
| Block 3 · JRaft | 11733.30 | 9421.48 | 15548.58 | 15.61 | 13.31 | 31.07 | 44.01 | 51.22 | 161.13 |

### Group 3 · [JSON](evidence/group3.json)

| Treatment | TPS | First | Second | Mean | P50 | P95 | P99 | P99.9 | CPU |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Block 1 · Reserve first | 10753.60 | 9751.40 | 11985.39 | 17.53 | 16.16 | 27.25 | 34.83 | 41.48 | 160.52 |
| Block 1 · main | 9814.19 | 8890.93 | 10951.42 | 19.02 | 18.46 | 30.33 | 39.47 | 42.75 | 165.41 |
| Block 1 · JRaft | 12153.62 | 9682.46 | 16318.40 | 15.06 | 12.80 | 28.41 | 47.12 | 59.26 | 156.25 |
| Block 2 · main | 9946.85 | 8832.12 | 11383.62 | 18.89 | 17.59 | 31.13 | 40.22 | 56.47 | 167.85 |
| Block 2 · JRaft | 11998.18 | 9397.67 | 16588.52 | 15.18 | 12.84 | 30.28 | 44.29 | 50.90 | 158.08 |
| Block 2 · Reserve first | 10577.04 | 9485.86 | 11951.89 | 17.77 | 16.58 | 28.08 | 38.31 | 42.10 | 162.35 |
| Block 3 · JRaft | 11714.81 | 9470.13 | 15354.17 | 15.60 | 13.11 | 32.51 | 42.90 | 48.89 | 158.69 |
| Block 3 · Reserve first | 10387.68 | 9225.40 | 11885.04 | 18.01 | 16.61 | 28.67 | 40.59 | 45.21 | 159.91 |
| Block 3 · main | 9721.91 | 8689.43 | 11032.85 | 19.35 | 18.37 | 30.29 | 37.54 | 45.66 | 166.63 |

Tests are per patch and may overlap. Each scored cell verified 16,384 receipts, three 16,896-row histories and index 16,897. Account data, host identities and machine paths are excluded.

Run `python3 -B evidence/public_replay.py` here. Only durations and counts are needed. Replay starts no new trial.
