# Observability：代码级记录和导出

**依据：**[可观测子系统](../12-Observability/00-README.md)、[指标模型](../12-Observability/01-Architecture-Metric-Model.md)、[热路径SPI边界](../12-Observability/14-Cardinality-Performance-SPI.md)。本轮只补类/方法，不再维护第二份指标名称表。

## 1. 具体类

```java
public final class AgentMetrics {
    public void increment(MetricId id);
    public void record(MetricId id, long value);
    public void publishSnapshot(long monotonicNanos);
}
public final class MetricsRegistry {
    public void register(MetricOwner owner, MetricSnapshotSource source);
    public List<MetricSnapshot> readPublishedSnapshots();
}
public final class PrometheusExporter {
    public void start(ExporterConfig config);
    public void close();
}
```

AgentMetrics 是具体内部 recorder，不提前新增多个抽象层/MetricsAgent。registry可以在冷路径分配；Hot Path的 MetricId 和 label组合在启动预注册，记录使用定长 primitive counters/histograms。

## 2. 跨线程快照

Agent owner维护可变计数 → 在duty-cycle边界发布双缓冲/版本化MetricSnapshot → HTTP exporter读取稳定published view。不能HTTP scrape直接遍历Replica/State HashMap或阻塞owner锁。

发布版本遵守内存可见性；exporter正在读取的snapshot不能原地覆写。copy-on-publish或双缓冲需要reader lifetime/sequence证明，不能只交换两个数组就假定永远无竞态。

## 3. 必须采集的代码落点

| 落点 | 信号 |
|---|---|
| ReplicaAgent admission | accepted/rejected、client/peer queue age |
| onDurability / Response<ReplicationResult> | local fsync latency、peer lag、commit delay |
| ReadBatcher | batch fill、confirmation数、失效、pending apply、p99 |
| StateAgent | apply/query耗时、失败index、finalization lag |
| StorageAgent | WAL/force失败、durable lag、磁盘空间门禁 |
| Sink owner | retry、unknown、cursor lag、retained bytes、ownership fence |
| RuntimeExecutionRegistry | active线程、executor队列、拒绝、未捕获错误 |

具体名称、bucket、label白名单引用12目录，不复制默认数值。per-Group/peer label只能按有限配置启用，不能将requestId、orderId、payload、路径作为label。

## 4. 诊断与健康

`DiagnosticSnapshot` 是owner按请求生成的有界只读视图；控制面可查term/role/commit/applied/queues，但不能得到可变Replica引用。请求需要permission、频率限制、最大Group数与deadline。

`HealthAssessment` 区分Node进程活着、Group可写、线性读可用、Sink落后和磁盘风险。Sink失败不能直接等同Raft quorum失败；Node线程存在也不能等同Group READY。

trace/span 可记录 Header.requestId、GroupId 和经脱敏的 Peer 身份作为**有界诊断关联**；不把 requestId、IdempotencyKey、业务 payload 或客户端原始 Header 扩展变成 metric label。诊断缺失不改变 term、quorum、membership 或客户端结果语义。

## 5. 测试

`OBS-01` scrape不阻塞Agent；`OBS-02` 高频更新读到完整snapshot；`OBS-03` 高Group数label上限；`OBS-04` 禁止字符串拼接/registry lookup进入每条日志热路径；`OBS-05` metric采集失败不改共识决策。

## 6. 避免反向依赖

`MetricOwner { ownerType, ownerName }` 在 observability.recording 定义，Runtime装配时由AgentIdentity转换。MetricsRegistry不接收Runtime类实例，也不通过反射读取它；observability不因指标注册产生对runtime的编译依赖。
