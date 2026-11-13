# Evidence / 证据与复现

[GitHub Actions run / 原始运行](https://github.com/smartscity/HyperRaft/actions/runs/43479903307)

## Qualification / 资格

36 sustained cases and 12 cold first writes are COMPLETE in their qualified input summaries. The steady qualification stamp binds completed correlation to the raw manifest. Report generation is offline; it does not rerun tests or timed work.

36 组持续负载与 12 组冷首笔来自已完成的资格记录。持续负载资格标记绑定原始清单及完整关联校验。本文件是离线报告证据，不声称另跑了一轮测试或计时。

This report is generated offline from preserved raw evidence and does not infer the workflow conclusion. Use the linked run and retained JUnit/build logs to determine final CI status. Passing tests is not a proof of every Raft failure schedule.

本报告离线读取已保留原始记录，不从报告生成成功推断整个 Actions 工作流成功。最终 CI 状态与实际 Java 测试数量以运行链接、JUnit 和构建日志为准。

| Runtime | Measured source commit |
|---|---|
| before | `e4fd19f9a910aa8bb8e9c46ddece76ac027d596e` |
| r5 | `cc881fb07940fc1566e9311b902b2c4e404bca7a` |
| s1 | `b7862af67b9952d76e94bd0d42f85a6285d3476e` |

## Environment / 环境

| Property | Value |
|---|---|
| architecture | amd64 |
| consistency | majority-durable-commit-and-leader-apply |
| cpuCores | 2 |
| cpuModel | AMD EPYC 9V74 80-Core Processor |
| disk | /dev/root |
| filesystem | ext4 |
| isolation | shared-client-server-cpu |
| jdkVendor | Eclipse Adoptium |
| jdkVersion | 21.0.13+9-LTS |
| memoryBytes | 8317927424 |
| os | Linux 7.0.0-1017-azure |

## Retained inputs / 已保留输入

| File | SHA-256 |
|---|---|
| [pipeline-summary.json](pipeline-summary.json) | `a7f92a4693b2bd390efa78f5feef0bf1ec65b8cf6939ad7c3c5c42ac0d12e46e` |
| [single-summary.json](single-summary.json) | `6ef60d7c159d62f8ec110b8f708bc2aa82692cd671f5b0e6fd32fd73c1f940a9` |
| [pipeline-paths.json](pipeline-paths.json) | `a952ff252dc9d549f71211e73e68afc62ef5a344e902a9a40b0f9c787e51104a` |
| [pipeline-deep-summary.json](pipeline-deep-summary.json) | `69b43aa47344b0c948884a79d252d580271d31f3d389bdba6051fecb36d9963c` |
| [measurement-receipt.json](measurement-receipt.json) | `29f13f3177a050134ddae5e4375ebfe9aaf8eff5c2fc5bdfd0b0df5b1e167bec` |
| [measurement-manifest.json](measurement-manifest.json) | `b8ec8573ab9bc65ac7cfbb248640e9f0535cd4666768726f173f435eb69797f9` |
| [cold-receipt.json](cold-receipt.json) | `6141223a20c13827bd1b82fc303caf26cb85695ecfd6e24b4eb71b7133163674` |
| [cold-manifest.json](cold-manifest.json) | `b1c74a3ca4a57ba6d786dabb7fa98f4f84ccb4245a9a32122b7049334bd024ea` |

[Input qualification and hashes](report-inputs.json) · [All stage statistics](pooled-stages.json) · [E2E/resources](pooled-fixed.json) · [Child views](pooled-children.json) · [Trial directions](stage-increments.json)

## Measurement limits / 测量边界

Three hosted repetitions, each using a fresh JVM with all three Raft nodes in that JVM, are descriptive evidence, not independent-request significance, multi-host capacity or production SLA. Agent-free fixed-work resources are process totals. Heap allocation excludes retained direct/native/mapped storage. Diagnostics include observer cost. JRaft 10/11 are N/A; uncorrelated first-ACK details remain UNKNOWN.

三次共享主机重复各自启动新 JVM，每次的三个 Raft 节点在同一个 JVM 内。这是描述性证据；不能把批次内请求当独立实验，也不是多机容量或生产 SLA。无 agent 的 CPU/堆分配是进程总量；堆分配不含保留的直接内存、native 或映射资源。诊断包含探针成本，JRaft 的 10/11 为 N/A，不能关联的首 ACK 子项为 UNKNOWN。

## Reproduce report only / 只重建报告

```sh
python3 -B scripts/benchmark/normal_path_optimization_report.py \
  --measurement /path/to/artifact/measurement \
  --cold-summary /path/to/qualified-analysis/single-summary.json \
  --output /path/to/new-report
```

The qualified analysis folder must also contain pipeline-paths.json and pipeline-deep-summary.json. The generator copies all referenced JSON files and writes both languages and Mermaid sources. A later local browser rendering must serialize the real SVG DOM before publishing SVG exports; fresh Actions reports therefore link to existing Mermaid sources rather than nonexistent SVG files.

[中文报告](README.zh-CN.md) · [English report](README.en.md)
