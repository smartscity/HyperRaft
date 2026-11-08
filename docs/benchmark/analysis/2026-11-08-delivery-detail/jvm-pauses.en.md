# JVM pauses: waiting for the JVM to resume, not continuous execution

All 18 diagnostic recordings checked: only P/H trial 1 and D/H trial 1 contain request-overlapping GCPhasePause events. No recorded event in other trials does not exclude all JVM/scheduling effects. Global pause events lack a request thread ID and must not be filtered solely by it.

![pause](jvm-pauses.en.svg)

| revision | engine | trial | region | Parent ms | GC ms | Clock P95 deviation ns |
|---|---|---:|---|---:|---:|---:|
| previous-notification | HYPERRAFT | 1 | 4.1 | 27.345 | 22.064 | 17 |
| detail-only | HYPERRAFT | 1 | 5.6 | 20.414 | 14.141 | 90 |

D trial 1: request-relative GC interval is 58.964128 → 73.105494 ms; one continuous callback-self segment is 58.711410 → 73.134933 ms. The full 14.141366 ms pause therefore lies inside this 14.423523 ms segment. Other segments bring the callback self total to 14.442 ms.

The code is `HyperRaftNormalLane.lambda$submit$0`: check status, record binding, decode the result and complete the Future. The complete callback crosses the request endpoint: 18.400303 ms wall, 1.182125 ms thread CPU, including children and post-request cleanup. Do not allocate those complete-call values to clipped segments or label all wall-minus-CPU as GC.

```java
leader.writeLocally(...).whenComplete((response, failure) -> {
    try {
        // Original failure/status checks precede decoding.
        AccountStageTrace.emit("BIND", ...);
        result.complete(codec.decodeResult(request, response.body()));
    } finally {
        pending.remove(result);
    }
});
```

This source excerpt omits branches. The overlap establishes that the JVM paused while this callback was active, not that this method caused the collection. The triggering allocation and why the pause lasted 14 ms remain unconfirmed.

Next: distinguish pause time from active code work in the report. Further optimization should correlate GC cause, heap changes, allocation stacks and safepoints, then validate probe-free controls. Removing cleanup, changing GC flags or moving GC to startup are not validated solutions. Further GC-specific experiments NOT RUN.

The figure overlays pauses on parent regions. Remaining color can still contain waits/unobserved work; it is not pure CPU. Never add pauses to stage totals or subtract across trials to claim actual speedup.

[Exact evidence](jvm-pauses.json) · [Raw callback event](callback-pause-evidence.json) · [Full report](README.en.md)

