# Remote attempt 1: artifact export failed / 远端第一次执行：工件导出失败

[Actions 43465110984](https://github.com/smartscity/HyperRaft/actions/runs/43465110984) ran source `d684e0a3819a838223ee9e2ef4897a5b9954cd0a`.

The workflow concluded **FAILURE** because GitHub rejected artifact creation after the repository/account artifact storage quota was reached. The API returned an empty artifact list. Correctness, checkpoint qualification, 36 sustained cases, 12 cold first writes and independent validation finished successfully before upload failed. These statements come from the preserved job log and step metadata; they are not a recovered raw Benchmark artifact.

工作流结论为 **FAILURE**：GitHub 工件存储额度已满，在创建工件时拒绝上传；工件列表为空。上传之前，正确性、固定版本资格验证、36 组持续负载、12 组冷首笔和独立复验均完成成功。依据是保留的控制台日志和步骤状态，不能当作已经取回并复算的 Benchmark 原始数据。

The console verifies **222 Python tests, 0 failures, 0 skips**, and a successful **17m35s** full clean build. It does not print the JUnit or inventory table: actual Java/JUnit, integration, native and individual gate counts remain **UNKNOWN**. The successful `require_pass` step attests that its gate check passed remotely; do not copy counts from another snapshot.

日志可以核实 **222 个 Python 测试、0 失败、0 跳过**，完整 clean build **17 分 35 秒成功**。日志未输出 JUnit 或门禁明细表，因此 Java/JUnit、集成、原生测试和逐类门禁数量保留 **UNKNOWN**。`require_pass` 所在步骤成功，说明远端门禁检查通过；不得从其他快照抄入数量。

No Mean/P99/CPU/allocation statistics were printed. The **2× target is NOT_VERIFIED**. This directory records execution and export failure, not a numerical performance comparison. Old reports and artifacts were not deleted and this attempt was not retried.

日志没有 Mean/P99/CPU/分配量统计，**2 倍目标为 NOT_VERIFIED**。本目录记录执行结果与导出故障，不是数值性能对比报告。没有删除旧报告或工件，也没有重跑这次执行。

- [Compact run metadata](run.json)
- [Job metadata](jobs.json) / [Steps](steps.json) / [Empty artifact list](artifact-list.json)
- [Execution evidence with log line references](execution-evidence.json)
- [Full decoded job log, gzip](job-132022042492.log.gz)
- [Evidence checksums](evidence-manifest.json)

`gzip -dc job-132022042492.log.gz` restores the complete connector-decoded UTF-8 text. Its SHA-256 is recorded in `execution-evidence.json`; this is not a claim about the unavailable raw-artifact ZIP. Complete API run metadata and the uncompressed log are also retained at `/tmp/hyperraft-path-43465110984-failure/`; that temporary location is not permanent archival storage.
