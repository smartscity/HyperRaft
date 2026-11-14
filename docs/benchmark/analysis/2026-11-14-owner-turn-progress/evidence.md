# Evidence / 证据与复现

[GitHub Actions run / 原始运行](https://github.com/smartscity/HyperRaft/actions/runs/43551596129)

## Qualification / 资格

27 sustained cases and 12 cold first writes are COMPLETE in their qualified input summaries. The steady qualification stamp binds completed correlation to the raw manifest. Report generation is offline; it does not rerun tests or timed work.

27 组持续负载与 12 组冷首笔来自已完成的资格记录。持续负载资格标记绑定原始清单及完整关联校验。本文件是离线报告证据，不声称另跑了一轮测试或计时。

This offline report does not infer workflow conclusion from numerical validation. Use the linked run and retained JUnit/build logs to determine final CI status. Passing tests is not a proof of every Raft failure schedule.

本报告离线读取原始证据；不从数值校验成功推断整个 Actions 工作流成功。最终 CI 状态与实际 Java 测试数量以运行链接、JUnit 和构建日志为准。

| Runtime | Measured source commit |
|---|---|
| before | `def7971754b065af7724c43d8d5b6aa6120ac85b` |
| r5 | `6739eb622fac7f9d0dcf5053389494b4eb43dacb` |

## Environment / 环境

| Property | Value |
|---|---|
| architecture | amd64 |
| consistency | majority-durable-commit-and-leader-apply |
| cpuCores | 2 |
| cpuModel | AMD EPYC 7763 64-Core Processor |
| disk | /dev/root |
| filesystem | ext4 |
| isolation | shared-client-server-cpu |
| jdkVendor | Eclipse Adoptium |
| jdkVersion | 21.0.13+9-LTS |
| memoryBytes | 8317935616 |
| os | Linux 7.0.0-1017-azure |

## Retained inputs / 已保留输入

| File | SHA-256 |
|---|---|
| [pipeline-summary.json](pipeline-summary.json) | `67355ef0ab8af2c96a5ad01823bf368c16f4604afee79be8b43b3be91031aa44` |
| [single-summary.json](single-summary.json) | `e79a9fdbd759e1617669a5ad75241bc0a26a6f567aef9fca1833ef237793b54e` |
| [pipeline-paths.json](pipeline-paths.json) | `e5b3b200f0719a1943893561af5ec2d4d4187d533205cd4bd0610a48d4d75f87` |
| [pipeline-deep-summary.json](pipeline-deep-summary.json) | `0643457fb5bd00240977206b92957d9b4adedff618143332d78d47580ac02dc4` |
| [measurement-receipt.json](measurement-receipt.json) | `f0f0c3f13e8fcb67d3ce1f731b978abff8d702d3ae850b38882c56af4f9954c2` |
| [measurement-manifest.json](measurement-manifest.json) | `86ec644e9bf672813133a36bb823e8eb969fdb90a1f4ea67352617f8f5a49fad` |
| [cold-receipt.json](cold-receipt.json) | `68d1be35b9d3924056912ec26617f9837c1b2b447e376a8bd3cc71d63fbf0af5` |
| [cold-manifest.json](cold-manifest.json) | `84a368bea80d37b85bc804abb9063927b061d0c20846de46f7c2d3580ec4c822` |

[Input qualification and hashes](report-inputs.json) · [All stage statistics](pooled-stages.json) · [E2E/resources](pooled-fixed.json) · [Child views](pooled-children.json) · [Trial directions](stage-increments.json)

## Measurement limits / 测量边界

Three hosted repetitions, each using a fresh JVM with all three Raft nodes in that JVM, are descriptive evidence, not independent-request significance, multi-host capacity or production SLA. Agent-free fixed-work resources are process totals. Heap allocation excludes retained direct/native/mapped storage. Diagnostics include observer cost. JRaft 10/11 are N/A; uncorrelated first-ACK details remain UNKNOWN.

三次共享主机重复各自启动新 JVM，每次的三个 Raft 节点在同一个 JVM 内。这是描述性证据；不能把批次内请求当独立实验，也不是多机容量或生产 SLA。无 agent 的 CPU/堆分配是进程总量；堆分配不含保留的直接内存、native 或映射资源。诊断包含探针成本，JRaft 的 10/11 为 N/A，不能关联的首 ACK 子项为 UNKNOWN。

## Reproduce report only / 只重建报告

```sh
python3 -B scripts/benchmark/normal_owner_turn_progress_report.py \
  --measurement /path/to/artifact/measurement \
  --cold-summary /path/to/qualified-analysis/single-summary.json \
  --output /path/to/new-report
```

The qualified analysis folder must also contain pipeline-paths.json and pipeline-deep-summary.json. The generator copies all referenced JSON files and writes both languages and Mermaid sources. A later local browser rendering must serialize the real SVG DOM before publishing SVG exports; fresh Actions reports therefore link to existing Mermaid sources rather than nonexistent SVG files.

[中文报告](README.zh-CN.md) · [English report](README.en.md)
