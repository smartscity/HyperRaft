# What was slow, what changed, and what remains

**Probe-free E2E first:** H three-trial mean D → S is 30.002 → 26.093 ms (-3.909 ms / -13.03%). JRaft S in the same matrix is 12.710 ms.

Control interpretation: assess H S-versus-D E2E alongside the J control. Unchanged J code still varies with cold startup and runner conditions. Three samples cannot exclusively attribute all H movement to initialization. P is the same-run old-revision control; do not substitute another run as baseline.

**Position 1: the old graph compressed unobserved internals into “admit”.** Result reservation now has its own boundary: acquire credit, construct result/notification, register. Reservation D → S mean is 9.531 → 0.708 ms. The complete 1.1 region is 18.109 → 11.662 ms.

The source change is narrow: initialize notification and state enum types when assembling the result ledger. Actual requests still reserve credit and bind logs at their original points; no fake warmup write is issued. All three S JVMs confirm named types loaded before ready, with initialization placement confirmed by the construction call chain.

**5.5: receipt retirement is no longer one opaque bucket.** These are three-trial means with the same D/S probe plan:

| Actual work | D ms | S ms | S − D |
|---|---:|---:|---:|
| Remove deadline record | 0.010 | 0.011 | +0.000 ms / +4.84% |
| Close result/notice and unregister | 0.133 | 0.065 | -0.068 ms / -51.18% |
| Return receipt credit | 0.002 | 0.001 | -0.001 ms / -45.89% |
| Update queue metric | 0.019 | 0.005 | -0.014 ms / -75.19% |
| Update client inflight metric | 1.123 | 0.054 | -1.069 ms / -95.15% |
| Create delivery task | 0.297 | 0.541 | +0.245 ms / +82.44% |
| Append to delivery list | 0.005 | 0.004 | -0.001 ms / -16.69% |

“Update client inflight metric” previously linked its decrement function on first use. The same function is now bound during metric-class initialization, retaining AtomicLong updates and the zero floor. Its measured operation changes from 1.123 → 0.054 ms. No required cleanup is removed and credits are not returned earlier.

**5.6: classification, metrics, Future callbacks, decoding and the driver are separated.** Means below are self wall time after observed children are removed; unobserved internals remain.

| Work inside the method | D ms | S ms |
|---|---:|---:|
| remaining result-adapter callback work (`lambda$submit$0`) | 4.930 | 0.050 |
| remaining result decoder entry (`decodeResult`) | 0.928 | 0.785 |
| driver timestamp capture and terminal object creation (`lambda$drive$3`) | 0.773 | 0.846 |
| write-status to metric-category mapping (`result`) | 0.730 | 0.002 |
| internal result-decoder callback (`lambda$decodeResult$5`) | 0.624 | 0.448 |
| terminal metrics recording (`completed`) | 0.410 | 0.141 |
| remaining server Future propagation (`lambda$submit$2`) | 0.103 | 0.119 |
| read result fields (`readResult`) | 0.051 | 0.032 |
| remaining byte decoder work (`decode`) | 0.017 | 0.013 |
| remaining delivery-task callback work (`lambda$delivery$1`) | 0.013 | 0.013 |

The status classifier retains its original switch. Construction calls the pure mapping once to prepare its generated table at startup. It sends no result and changes no success condition. Individual JDK Future CAS/allocation operations are not instrumented; callback self time is not “pure Future cost”.

**Do not attribute the entire 5.6 decrease to initialization.** D trial 1 spent 20.414 ms in 5.6, including a recorded 14.141 ms JVM-wide GC pause entirely inside adapter callback self time. The thread was paused; this was not 14 ms of Future execution. D trials 2/3 are 1.311 / 4.013 ms; S trials are 2.225 / 2.548 / 2.570 ms. No corresponding pause was recorded in S; this does not establish that initialization eliminated GC. Classifier preparation and this spike are separate findings.

![GC pause](jvm-pauses.en.svg)

[Exact pause/code intersections, including all 18 diagnostic checks](jvm-pauses.en.md)

The largest currently observed S self bucket in 5.6 is: **driver timestamp capture and terminal object creation — 0.846 ms**. This identifies a method boundary, not the internal cause of every microsecond.

**Why JRaft differs.** The J adapter in this Benchmark also encodes and returns business results, through its FSM task callback chain rather than H’s local result ledger and separate result worker. S position 5 H/J means are 7.673 / 2.812 ms. Compare this common position-5 boundary; do not invent a J “zero-ms receipt retirement” measurement.

## Next steps tied to measured work

1. Test symmetric startup preparation for the driver terminal object. This is Benchmark bookkeeping, not Raft replication. Correlate same-thread `FixedAccountDriver$Terminal` loading, then compare both probe-free engines. NOT RUN; no claimed gain.
2. If delivery-task construction dominates 5.5, independently compare the capturing lambda with an explicit immutable delivery task, separating first linkage, allocation and callback work. Preserve retire-before-dispatch and State isolation. NOT RUN.
3. Correlate remaining 1.1 receipt/factory work with allocation/loading instead of calling it queue wait. Change queue scheduling only when 1.3 supports it; preserve index, term, failure and credit ownership.
4. Retain the initialization change and evidence, then use separately authorized cold-start repetitions and sustained load to assess variability and tails. Three first writes do not establish P99 or throughput gains; those follow-ups were not run.

[Full twelve-position report](README.en.md) · [All focused boundaries and JVM evidence](detail.en.md).

