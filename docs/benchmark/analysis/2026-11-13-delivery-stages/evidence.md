# Evidence / 证据与复现

[GitHub Actions run / 原始运行](https://github.com/smartscity/HyperRaft/actions/runs/43429919913)

## Qualification / 资格

36 sustained cases and 12 cold first writes are COMPLETE in their qualified input summaries. The steady qualification stamp binds completed correlation to the raw manifest. Report generation is offline; it does not rerun tests or timed work.

36 组持续负载与 12 组冷首笔来自已完成的资格记录。持续负载资格标记绑定原始清单及完整关联校验。本文件是离线报告证据，不声称另跑了一轮测试或计时。

The workflow conclusion is not asserted here while this report is generated inside that workflow. Use the linked run and retained JUnit/build logs to determine final CI status. Passing tests is not a proof of every Raft failure schedule.

报告在 Actions 运行中生成，因此这里不预先宣称整个工作流成功。最终 CI 状态与实际 Java 测试数量以运行链接、JUnit 和构建日志为准。

| Runtime | Measured source commit |
|---|---|
| before | `cbbb09838134b5d508fc12a475762b887f079e60` |
| r5 | `044d6ce9412a59d603031fadb1d6715c646f6bd3` |
| s1 | `19d09954f5926dfcf3f90356bce0cbe443f2ff7f` |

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
| memoryBytes | 8317935616 |
| os | Linux 7.0.0-1017-azure |

## Retained inputs / 已保留输入

| File | SHA-256 |
|---|---|
| [pipeline-summary.json](pipeline-summary.json) | `5ef9f61edd913f193da96625270a95a42e71cf9c99a384ca3ab83a1a22bba560` |
| [single-summary.json](single-summary.json) | `f7c1e940da805b6f938b6509ce35f7f80e09fcd1bda0886484fe28d56168b11d` |
| [pipeline-paths.json](pipeline-paths.json) | `80c079a64ccf75ea271a0bb57ab585c42af09918a1fc2674ea669bacb3aafabc` |
| [pipeline-deep-summary.json](pipeline-deep-summary.json) | `585bfb9a5639fbeeebeeb49580ac8a198bb63c4e86c3612bc625d871cb4d5882` |
| [measurement-receipt.json](measurement-receipt.json) | `d20f8d83573e0d307dc7a2dcea342c9cd53122c68be3af284ea936b6497e7acf` |
| [measurement-manifest.json](measurement-manifest.json) | `d9181476e24339d225275e4093a01d4e35ef1f37fd94cbf51071ba2aa2693f30` |
| [cold-receipt.json](cold-receipt.json) | `f14c46e41111d92d6965790903191308600d060c241a0f60b1b69c35caa8985b` |
| [cold-manifest.json](cold-manifest.json) | `dd60145c61fa38aab4dc7d37d3cc610c0eb9ceca451917fd1157b7d036cba35b` |

[Input qualification and hashes](report-inputs.json) · [All stage statistics](pooled-stages.json) · [E2E/resources](pooled-fixed.json) · [Child views](pooled-children.json) · [Trial directions](stage-increments.json)

## Measurement limits / 测量边界

Three hosted repetitions, each using a fresh JVM with all three Raft nodes in that JVM, are descriptive evidence, not independent-request significance, multi-host capacity or production SLA. Agent-free fixed-work resources are process totals. Heap allocation excludes retained direct/native/mapped storage. Diagnostics include observer cost. JRaft 10/11 are N/A; uncorrelated first-ACK details remain UNKNOWN.

三次共享主机重复各自启动新 JVM，每次的三个 Raft 节点在同一个 JVM 内。这是描述性证据；不能把批次内请求当独立实验，也不是多机容量或生产 SLA。无 agent 的 CPU/堆分配是进程总量；堆分配不含保留的直接内存、native 或映射资源。诊断包含探针成本，JRaft 的 10/11 为 N/A，不能关联的首 ACK 子项为 UNKNOWN。

## Reproduce report only / 只重建报告

```sh
python3 -B scripts/benchmark/normal_delivery_review.py \
  --measurement /path/to/artifact/measurement \
  --cold-summary /path/to/qualified-analysis/single-summary.json \
  --output /path/to/new-report
```

The qualified analysis folder must also contain pipeline-paths.json and pipeline-deep-summary.json. The generator copies all referenced JSON files and writes both languages and Mermaid sources. A later local browser rendering must serialize the real SVG DOM before publishing SVG exports; fresh Actions reports therefore link to existing Mermaid sources rather than nonexistent SVG files.

[中文报告](README.zh-CN.md) · [English report](README.en.md)
