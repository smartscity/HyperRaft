# JVM 暂停：代码在等 JVM 恢复，不是在一直执行

检查全部 18 次诊断记录：只有 P/H 第 1 次和 D/H 第 1 次记录到覆盖请求的 GCPhasePause。其他记录未发现不等于排除所有 JVM/调度影响。全局暂停事件没有请求线程 ID，不能只按请求线程过滤。

![pause](jvm-pauses.zh-CN.svg)

| revision | engine | trial | region | 父区间 ms | GC ms | 对时 P95 偏差 ns |
|---|---|---:|---|---:|---:|---:|
| previous-notification | HYPERRAFT | 1 | 4.1 | 27.345 | 22.064 | 17 |
| detail-only | HYPERRAFT | 1 | 5.6 | 20.414 | 14.141 | 90 |

D 第 1 次：GC 区间相对请求为 58.964128 → 73.105494 ms；回调自身的这一个连续片段是 58.711410 → 73.134933 ms。因此 14.141366 ms 暂停完整落在 14.423523 ms 片段里。该回调还有其他片段，合计自身 14.442 ms。

对应代码位于 `HyperRaftNormalLane.lambda$submit$0`：检查结果状态、记录绑定、解码结果并完成 Future。完整回调跨过了请求结束点：墙钟 18.400303 ms、线程 CPU 1.182125 ms，含子调用和请求结束后的清理。不能把这两个完整调用数字直接分摊给上面的裁剪片段，也不能把墙钟减 CPU 一律称作 GC。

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

这是省略分支的源码摘录；暂停覆盖只说明这段代码执行期间 JVM 停住了，不证明是本方法分配触发 GC。回调中的哪次分配触发回收、为何停了 14 ms，现有事件尚不能确认。

处理顺序：先在报告中把暂停与业务代码时间分开解释；若继续优化，关联 GC 原因、堆变化、分配栈与安全点，再用无探针对照复验。不直接删除清理、换 GC 参数或把 GC 前移当成已验证方案。更多 GC 专项试验 NOT RUN。

本图只是在父区间上叠加暂停，剩余颜色仍可能包含其他等待/未观测代码，不等于纯 CPU。不得将暂停再加到步骤总时间，亦不得跨试次扣除后声称实际提速。

[Exact evidence](jvm-pauses.json) · [Raw callback event](callback-pause-evidence.json) · [Full report](README.zh-CN.md)

