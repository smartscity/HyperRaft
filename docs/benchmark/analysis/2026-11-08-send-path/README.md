# 普通写入：把首次发送前的等待逐点拆开

- [中文完整报告](final-report.zh-CN.md)
- [English report](final-report.en.md)
- [ACK 等待总账](ack-summary.zh-CN.svg) / [English](ack-summary.en.svg)
- [HyperRaft / JRaft ACK 路径](ack-flow.zh-CN.svg) / [English](ack-flow.en.svg)
- [核心资源位置对比](overview.zh-CN.svg) / [English](overview.en.svg)
- [验证记录](verification.json) · [原始证据与复现](../../evidence/2026-11-08-send-path/README.md)

两轮数据分别保留：第一轮给无探针全程与十二项比较；补充轮把 ACK
到达前、进入临界区、入队后等待和实际处理分开。补充轮 HyperRaft
本地写完后到首次发送为 4.657 ms，JRaft 0.933 ms。HyperRaft 其中
0.944 ms 发生在上一批 ACK 到收包入口之前，0.958 ms 发生在 ACK 已入队
之后；后者约 0.899 ms 与协议线程其他工作重叠。完整原始请求全部保留。

这次没有修改生产算法。观察到等待位置，不等于已证明能等量删掉耗时；
候选改动仍为 NOT RUN。JRaft 缺少同边界的 ACK 入队计时，图中明确标为
UNKNOWN。旧报告与原始数据均保留，不能拿不同 runner 的数值差当优化收益。
