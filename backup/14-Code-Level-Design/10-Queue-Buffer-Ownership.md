# Queue / Buffer：有界交接与一次性完成

**依据：**[队列容量与策略](../08-thread-model/12-Queue-Handoff.md)、[物理 record](../07-Data-Structures/runtime/32-Physical-Record-Rules.md)、[统一资源](../08-thread-model/Thread-Resource-Factory.md)。本章定义 API/算法，不重新复制容量表。

## 1. 类和关键方法

```java
public interface HandoffPort<R> {
    AdmissionResult tryPublish(R record, CompletionToken reservedReturn);
}
public final class CompletionCredits {
    public boolean tryReserve(int count, CreditReservation target);
    public void release(CreditReservation reservation);
}
public interface BufferLease extends AutoCloseable {
    long handleId();
    long generation();
    int length();
    BufferLease retain();
    @Override void close();
}
```

`HandoffPort` 为 Runtime 内部类型；泛型代表一种具体 record family，不接受 `Object`/任意 Action。热路径使用预分配 record/view 和 token slot，示例签名不是每条消息分配对象的要求。

## 2. Admission 算法

```text
reserve payload bytes
reserve request tracking slot
reserve downstream work budget
reserve terminal completion capacity
reserve any later-stage capacity required before execution becomes irreversible
if any reserve fails:
  release prior reservations in reverse order
  return NOT_ACCEPTED / BUSY

populate complete record into a privately held slot
publish with release ordering
consumer acquires slot and copies fixed fields to owner-local pending state
retain payload lease if use outlives slot
release ring slot independently of retained payload
```

credit 是许可，不等于 slot 下标，也不等于新建一个线程安全对象。SPSC 每 owner pair 持有局部计数；MPSC ingress 使用经过验证的 bounded 原语。共享 StateAgent 的实际等待/返回容量必须覆盖所有 ReplicaAgent 的已分配总 credit。

## 3. 已接受任务的终结

`CompletionToken` 包含 `(owner,slot,generation,operationId)`。成功、失败、取消、超时竞争一个 terminal 标志，只有一个可以产生客户端结果。资源 token 分为“结果槽”和“底层在途资源”；前者完成不表示后者已停止。

网络 deadline 到期后仍有 storage/adapter callback：旧结果不再发送，callback 仍必须完成底层资源释放。不能因为超时提前归还仍被 DMA/编码/异步库持有的 Buffer。

返回通道不丢失的条件是 **同时在途的最大 terminal 消息数不超过为它们预留的槽位**。取消通知、失败通知不能偷偷变成第二条未预留的 terminal；可用独立有界控制通道或 owner-local flag 发信号，最终只回一条 completion。

## 4. Ring slot 与 Buffer lease 分离

```text
ring slot: claim → fill → publish → acquire → copy metadata → release
payload:   acquire lease → retain for consumers → last consumer finishes → release
```

不要让慢 Sink 长期占住一个 Disruptor slot；消费者拷走 handle+generation 后可释放 slot，payload 另用 lease 固定。读 slot 的 generation 防 stale handle，不能替代引用计数/独占转移。

发生 claim 后的异常必须完成库定义的 abort/publish tombstone 路径，不能留下永久的 publication gap。没有 abort 的 ring 协议使用可识别的 CANCELLED record，并释放先前 credit。

### Bytes / DirectBuffer 的边界复制预算

[Bytes](../07-Data-Structures/data/01-Bytes.md) 是 `api.data` 的只读借用契约；标准 `codec.data.DirectBufferBytes` 在同一个受 lease 保护的物理区域上提供视图。重绑定仅发生在所有消费者退出后。`DirectBuffer` 自身可暴露底层数组/ByteBuffer，因此只读性由 API 与独占/lease 所有权共同保证，不能仅靠 `immutable` 标签。[Agrona 官方接口](https://github.com/aeron-io/agrona/blob/master/agrona/src/main/java/org/agrona/DirectBuffer.java)列有底层访问方法。

| 边界 | 允许/必需的物理复制 | 不允许的额外复制与生命周期 |
|---|---|---|
| Aeron 接收回调 → Runtime owned payload | 若处理跨出回调/ duty cycle，需有界 ownership copy 或已验证的独占重组转移 | 不能异步保存 Aeron 回调的借用 buffer；FragmentAssembler 重组本身会复制 |
| Codec 解析 → Bytes / Core | 同一 lease 上重绑定预分配视图，无 payload clone | Core 不见 DirectBuffer、ByteBuffer、地址；不可在每条目 `toArray()` |
| ReplicaAgent → StorageAgent / StateAgent | 交接 handle+generation、预留 credit、retain 同一 owned payload；slot 可独立复用 | 不因跨 Agent 再复制 payload；不能把 slot 生命等同 payload 生命 |
| WAL | 按存储格式编码到受管 WAL 输出区域及 OS 写入可有必要复制 | 不为包装 Bytes 再做中间 byte[] 全量复制；force 前不报 durable |
| Aeron 发送 | `offer()` 会复制源数据到 publication log；满足长度/所有权约束时 `tryClaim()` 可直接编码到 claim | 不承诺全链路 zero-copy；claim 必须在有效期内 commit/abort |
| 压缩/解压 | 编码到独占目的 lease 的变换是必要输出；解压同理 | 不在相同 payload 的每次交接重复解压/拷贝 |

Aeron 对 `offer()`/`tryClaim()`、接收回调有效期和重组的行为见[官方说明](https://aeron.io/docs/aeron/publications-subscriptions/)。验收目标是**交接不额外复制、稳态不逐条分配、生命周期安全**，并记录边界复制字节数、allocation/op、吞吐和尾延迟；不是全链路零复制承诺。外部调用对象分配与内部热路径分开测量。

## 5. 优先级与进展

已有队列预算中预留协议关键工作份额：HardState、必要的 durable completion、Peer 心跳/投票不能被用户 ingress 独占。**LLD 决策：**以预算分区实现，而不是额外开无限高优先级队列；分区比例作为启动参数验证。普通业务 saturation 仍须持续 poll peer 和 drain completions。

State Work 的 range notification 可合并为 max toInclusive，但请求结果不能合并丢失。Sink notification 可以丢后重扫，仅当事件源已经满足可恢复性条件；其他 admitted work 不适用这个规则。

## 6. 拒绝与异常

| 边界 | 处理 |
|---|---|
| client/read 新请求 | `BUSY + NOT_ACCEPTED` |
| 已提交 State range 暂不能发布 | owner 保留待派发范围，按预算重试 |
| snapshot/archive 尚未开始 | DEFER，保留来源 |
| callback completion | admission 已预留；失败视为内部资源协议错误 |
| 用户 handler 执行异常 | 对应 Group/Sink fault，不让异常退出共享 owner loop |

禁止在 hot owner 上 `put`、`take`、`Future.get`、锁等待、无限 offer 重试。可选 Disruptor 的 producer/wait strategy 沿用线程文档，不新增专属 ReadBatcher consumer。

## 7. 验证

`Q-01` 任意一步 reservation 失败必须回到原 credit；`Q-02` completion/cancel/timeout 任意乱序恰好一次终结；`Q-03` slot 复用不影响 pinned payload；`Q-04` late generation 回包不能完成新请求；`Q-05` user queue 满仍能选举及处理 durability；`Q-06` 停机释放所有 lease/credits。
