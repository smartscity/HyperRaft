# RECORD / SBE over fixed Aeron

The user requests a real GitHub Actions performance comparison. SBE encodes
business messages; Aeron transports bytes. Compare the existing RECORD and SBE
strategies over identical Aeron, and independently measure codec round trips.
This does not compare alternative network transports. Reuse Benchmark quick;
no new workflow, production protocol, schema migration or performance tuning.

| Owner | Responsibility / invariant | Pattern |
|---|---|---|
| CounterEncoding | Choose the existing CommandCodec strategy at startup | Strategy / Factory |
| CounterSbeCodecs | Benchmark-owned generated command/result schema; bounded lengths, independent decoded arrays | Adapter / immutable Builder |
| BenchmarkCluster | Inject one thread-safe codec into existing server/client assembly | Existing composition; one immutable collaborator |
| CodecComparisonCase | Fixed bounded scenario and truthful wire-size metadata | Reuse Runner / Reporter / Execution |
| CodecRoundTripBenchmark | Thread-owned inputs; JMH consumes returned values | Standard JMH lifecycle, no custom timing loop |
| comparison script | Serial process budget, ABBA order, raw hashes and report validation | Existing execution utilities / Pipeline |

No Core/Runtime/Server owner gains fields or branches. No per-Group worker or
live encoding state is introduced. State, Abstract Factory, Chain and Observer
are unnecessary: this experiment chooses immutable strategies and reuses native
resource lifecycles. Each end-to-end case uses fresh isolated storage; encoded
logs are never shared across strategies. Existing Quick keeps CounterCodec.

Plan: one hosted runner; four separate JVMs RECORD/SBE/SBE/RECORD; each has
3 nodes / 1 Group / 4 clients / 8 inflight / 2 stripes, 5 s warmup and 15 s
measurement. Success still requires majority durable commit and leader apply;
all replica counters must converge. Same delta=1 + 20 padding bytes = 28 business
bytes. The existing Runner's scenario payloadBytes=32 denotes the legacy Counter
representation; report each strategy's actual encoded request/result bytes.
Aeron remains UDP loopback, shared driver/CPU/JVM per case. Do not interpret a
codec size advantage as a pure CPU effect or these results as distributed capacity.

JMH 1.37: request and result round trips, RECORD/SBE, one thread/fork per case,
2 x 1 s warmup + 3 x 1 s measurement, ns/op plus GC allocation profiler. Total
end-to-end warmup/measurement is 80 s; JMH 20 s, plus startup/build/drain/report.
Measure job limit stays 8 minutes, report 2 minutes; comparison process deadline
5 minutes. No automatic repeat. Failure, timeout, source drift, incomplete sample,
incorrect accounting or environment mismatch invalidates the comparison and
retains raw evidence. Two samples per encoding are hosted observations, not a
formal baseline or statistically established superiority.

Local validation: Benchmark framework 48 tests / zero failures, errors or skips;
Java 21 installDist PASS (targeted build 48 s; full framework regression 5m 30s).
Python scheduler/report policy 39 tests PASS. JMH list-only inspection confirms
both methods; it is not a timed measurement. YAML parses and documentation link
validation passes. Architecture review confirms only BenchmarkCluster receives
one immutable codec collaborator; Strategy/Factory and generated Adapter reuse
existing contracts. No production ownership or lifecycle changes.

Status: IMPLEMENTED / LOCAL_VERIFIED. Remote correctness and actual timed
results NOT_RUN until the requested Actions execution. Raw local evidence:
[codec validation](../benchmark/evidence/2026-10-29-record-sbe/local/receipt.json).
