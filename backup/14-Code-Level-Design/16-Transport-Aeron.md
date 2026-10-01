# Transport：Aeron 边界与协议入口

**归属：**`hyperraft-transport`，服务端 poll/send 由 ReplicaAgent 调用，SDK 由 ClientExecution I/O owner 调用。依据：[协议矩阵](../05-System-Architecture/05-Protocols-Dependencies.md)、[外部线程](../08-thread-model/11-External-Threads.md)。

## 1. 接口

```java
public interface PeerTransport extends AutoCloseable {
    int poll(PeerFrameConsumer consumer, int fragmentLimit);
    SendStatus trySend(NodeId target, EncodedFrame frame);
    TransportRouteStatus ensureRoute(NodeId nodeId, Endpoint endpoint);
    @Override void close();
}
public interface ClientChannel extends AutoCloseable {
    int poll(ClientFrameConsumer consumer, int fragmentLimit);
    SendStatus trySend(TransportRoute route, EncodedFrame frame);
    @Override void close();
}
```

consumer 在 poll 调用的 owner 上运行，只负责验证/构造借用 view/owner-local 分发；Aeron Driver 网络线程不直接修改 Replica。`ensureRoute` 不能在 hot path 做同步 DNS/注册请求；由预先准备的 directory/异步连接结果驱动。

## 2. 返回码归一化

`SendStatus = ACCEPTED / BACK_PRESSURED / NOT_CONNECTED / RETRY_ADMIN / CLOSED / FAILED`。ACCEPTED 只表示本地 transport 已接收数据，不是对端 durable，也不是 Raft Commit。

Aeron `offer` 在成功返回前将源字节复制到其 log buffer，源 Buffer 可在该成功调用之后释放；失败重试仍需保留原始 frame。`tryClaim` 成功后必须在 claim 生命周期内 commit 或 abort，且受最大 payload 限制；不能 pin 源 Buffer 到“等对端 Raft ACK”才释放来冒充零拷贝必要条件。[Aeron 官方接口说明](https://aeron.io/docs/aeron/publications-subscriptions/)

## 3. 收包与借用

```text
Aeron fragment
 → bounded assembler with declared max frame bytes and in-flight assembly count
 → validate lengths/version/CRC/cluster and authenticated source
 → decode logical request view
 → resolve Group owner
 → synchronously process or retain/copy into owner-owned arena
 → release borrowed transport memory before poll reuses it
```

不能把 FragmentHandler 给出的 Buffer 直接塞入异步 Storage queue。大消息重组有总内存/超时上限，不能根据不可信 decodedLength 无限制申请内存。

## 4. 消息关联

逻辑通信统一使用 [Header](../07-Data-Structures/message/01-Header.md) + `Request<T>` / `Response<T>`；GroupScope 含 clusterId/groupId，ClusterScope 仅含 clusterId。PeerParty 为 NodeId，ClientParty 为 ClientSessionId；target 类型随消息 family 校验，不强迫 Client 冒充 Node。Codec 的物理 frame 另带 family/type/version 与鉴权覆盖所需字段。Runtime 对认证连接、Header.requestId、scope、source/target、sessionGeneration 和 pending 协议上下文逐一匹配；Core 只接收验证后的领域身份/协议体，不解析 IP、trace 或物理 header。

配置变更、ReadIndex 和 Snapshot chunk 分别有其逻辑 context，不把一个 transport correlationId 同时当 durable operationId。进程重启后的 sender incarnation 防止复用旧 correlation 被误接受。

## 5. 安全边界

`TransportAuthenticator` 验证 peer/session 来源；服务端 `ServerControlAuthorizer` 每次验证管理权限。Aeron UDP 本身不代表已加密/已认证。开发 profile 可以明确配置可信隔离网段模式，生产鉴权材料、密钥轮换与网络隔离必须由部署方案落实；未配置时管理写请求 fail closed。

身份合法不等于对方一定是本 Group Leader：Core 仍检查 term/membership/日志；注册表不得授予投票权。SDK 暴露 control() 不代表调用者拥有管理权限。

## 6. 所有权与公平性

一个 ExclusivePublication 只由其 owner 使用；多个 owner 共享时使用实际线程安全 publication 或专属 outbound mailbox，不能并发调用非线程安全对象。发布资源按 Node/endpoint/session 复用，不为每个 Group 盲目创建 Aeron term buffers。

client ingress 限流不能让 peer 投票/心跳无法 poll；发送背压时保留 bounded pending frame，并返回 duty cycle 继续其他协议任务，不原地循环等待网络。

## 7. 测试

`TR-01` offer accepted ≠ peer ACK；`TR-02` poll borrow 异步转交必须 copy/pin；`TR-03` fragment 超长/重复/缺片；`TR-04` 两个 Group 不串 correlation；`TR-05` 未鉴权 control 拒绝；`TR-06` 背压仍处理 peer timeout；`TR-07` tryClaim 异常路径不留未发布洞。

## 8. 类型依赖检查

`TransportRoute` / `TransportRouteStatus` 属于 transport，不能导入 `client.routing.ClientRoute`。SDK先把Group路由转为endpoint/session的TransportRoute；Transport只处理物理连接状态。`InstallSnapshotRequest` 是 `Request<InstallSnapshotRequest>` 的 core 逻辑请求体，`InstallId` 是安装身份，`SnapshotChunk` 是 codec 的物理数据；解码在 Codec，安装编排在 Runtime，Core 不能访问 chunk buffer。
