# Evidence / 证据与复现

[GitHub Actions run / 原始运行](https://github.com/smartscity/HyperRaft/actions/runs/43258599799)

## Qualification / 资格

63 sustained cases and 12 cold first writes are COMPLETE in their qualified input summaries. The steady qualification stamp binds completed correlation to the raw manifest. Report generation is offline; it does not rerun tests or timed work.

63 组持续负载与 12 组冷首笔来自已完成的资格记录。持续负载资格标记绑定原始清单及完整关联校验。本文件是离线报告证据，不声称另跑了一轮测试或计时。

Final workflow conclusion: SUCCESS. The complete artifact ZIP digest, JFR/cold qualification, independent request statistics and rendered inputs have been checked locally. [Publication qualification](publication/qualification.json) records the exact gates. Passing tests is not a proof of every Raft failure schedule.

最终工作流 SUCCESS；完整 ZIP 摘要、JFR/冷首笔资格、逐请求统计和渲染输入均已在本地核对。详见 [最终资格记录](publication/qualification.json)、[实际 JUnit](publication/junit-summary.json) 和 [153 项门禁](publication/gate-results.md)。889 个 Java 测试记录，0 失败/错误；5 个默认禁用诊断记录由独立 profile 任务覆盖。

| Runtime | Measured source commit |
|---|---|
| before | `814266c02da33b738078fe6ee0e929b190d058f4` |
| r5 | `2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa` |
| s1 | `a33b9bc95529cc23acc1649ca4722711421b7592` |
| s2 | `ac5871fad94f87af3911dc49787e1b423773b645` |
| s3 | `3a8def2266e4d31fa7cd2ddae7021e495fcb9d83` |
| s4 | `5ac24970817dc5b032bfdbf5994fbddc0b92acf7` |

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
| [pipeline-summary.json](pipeline-summary.json) | `797891423e57cb30ca375f0a730bdcbb30f93d84139576ca5d6954e09bd390eb` |
| [single-summary.json](single-summary.json) | `bfe0074a4b2eb5ac00b0df9a20ff14aacabde1ecff8def7a821e42fa9978b854` |
| [pipeline-paths.json](pipeline-paths.json) | `21f2d90b2934003f470b4015f7e68c5885fbb78918362b4288a30835879e465a` |
| [pipeline-deep-summary.json](pipeline-deep-summary.json) | `b31e4886e12eec53bfa6f60306e5cc9d688fe860202b6f497d5b4b41a2f0cd39` |
| [measurement-receipt.json](measurement-receipt.json) | `01a02b1a00ca7a4405f58a7a2ef14afb2c1d0a451172e8f844e2c2ae68334c5d` |
| [measurement-manifest.json](measurement-manifest.json) | `79eab935daec40e15d8588ddc31d2ed5f8ef1a1289faa6abc586b45fe627773c` |
| [cold-receipt.json](cold-receipt.json) | `0846c45632efe8849b23d28824c50489247ebd782f2fd35fc3387e97f64a6462` |
| [cold-manifest.json](cold-manifest.json) | `89f33ab439aff7977ce9d88dbb5e0e5df1a550e65fd3c81f51750b07dc484020` |

[Input qualification and hashes](report-inputs.json) · [All stage statistics](pooled-stages.json) · [E2E/resources](pooled-fixed.json) · [Child views](pooled-children.json) · [Trial directions](stage-increments.json)

## Measurement limits / 测量边界

Three hosted repetitions, each using a fresh JVM with all three Raft nodes in that JVM, are descriptive evidence, not independent-request significance, multi-host capacity or production SLA. Agent-free fixed-work resources are process totals. Heap allocation excludes retained direct/native/mapped storage. Diagnostics include observer cost. JRaft 10/11 are N/A; uncorrelated first-ACK details remain UNKNOWN.

三次共享主机重复各自启动新 JVM，每次的三个 Raft 节点在同一个 JVM 内。这是描述性证据；不能把批次内请求当独立实验，也不是多机容量或生产 SLA。无 agent 的 CPU/堆分配是进程总量；堆分配不含保留的直接内存、native 或映射资源。诊断包含探针成本，JRaft 的 10/11 为 N/A，不能关联的首 ACK 子项为 UNKNOWN。

## Reproduce report only / 只重建报告

```sh
python3 -B scripts/benchmark/normal_structural_review.py \
  --measurement /path/to/artifact/measurement \
  --cold-summary /path/to/qualified-analysis/single-summary.json \
  --output /path/to/new-report
```

The qualified analysis folder must also contain pipeline-paths.json and pipeline-deep-summary.json. The generator copies all referenced JSON files and writes both languages and Mermaid sources. A later local browser rendering must serialize the real SVG DOM before publishing SVG exports; fresh Actions reports therefore link to existing Mermaid sources rather than nonexistent SVG files.

[中文报告](README.zh-CN.md) · [English report](README.en.md)
