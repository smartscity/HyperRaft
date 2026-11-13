# Final acceptance and reproduction / 最终验收与复现

**Delivery and evidence COMPLETE; correctness PASS; performance adoption NOT ACCEPTED.**

**实现与证据交付完成；正确性通过；性能采用未通过。** 本分支仍保留已测 B，供审阅和后续独立实验；没有合并、发布、部署或声称超过 JRaft。

## Source and run / 来源与运行

[Actions 43429919913](https://github.com/smartscity/HyperRaft/actions/runs/43429919913) completed successfully on 2026-11-13. Source/common harness: `044d6ce9412a59d603031fadb1d6715c646f6bd3`. D: `cbbb09838134b5d508fc12a475762b887f079e60`; A: `19d09954f5926dfcf3f90356bce0cbe443f2ff7f`; B production: `89c171ec6c92a31142f6a4ca12d71f3ca4ae0bed`.

The final publication adds offline analysis, prose and diagrams only. Production Java, tests, build inputs, workflow and dispatch were not changed after the measured common-harness commit. The current production implementation remains B; the report generator hashes are recorded separately. Earlier checkpoint NOT_RUN statements in the implementation log describe their historical checkpoint, not this completed run.

最终发布只补离线分析、文字、图表；测量后没有修改生产 Java、Java 测试、构建输入、工作流或 dispatch。当前生产实现仍为 B；报告生成器摘要单独记录。实施记录里的早期 NOT_RUN 是当时状态，本轮最终状态见下表。

| Evidence / 证据 | Observed result / 实际结果 |
|---|---|
| Full clean build / 全量 clean build | PASS, 17m56s; measured source above |
| Java JUnit entries / Java 测试记录 | 891 entries: **886 passed**, 0 failures/errors, **5 skipped** in ordinary test task |
| Native tasks / 独立原生任务 | 6 normal-stage + 7 single-write tests PASS; the five skipped test methods run through these dedicated tasks, with parameter expansion |
| Integration / 集成 | 203 passed |
| ACTIVE_GATE | 131 / 131 PASS |
| ARCHITECTURE_GATE | 22 / 22 PASS |
| MISSING_TEST | 0 |
| Hosted Python / Actions Python | 197 PASS |
| Final offline Python / 最终离线 Python | 200 PASS, including three exclusive-overlap checks |
| Physical extractor mutation checks / 物理计数异常检查 | 8 PASS: missing remains UNKNOWN; known mismatch/rollback rejected; extra follower entry disclosed |
| Sustained / 持续负载 | 36 COMPLETE; 605.771 seconds, no timed retry |
| Cold / 冷首笔 | 12 COMPLETE; 150.009 seconds, no timed retry |
| Fixed-work independent recalculation / 无阶段探针独立复算 | 24 cases, 98,304 requests, 256 numerical comparisons PASS |
| Diagnostic independent recalculation / 诊断独立复算 | 12 cases, 24,576 requests, 371 comparisons PASS |
| Six stage-5 children / 第 5 项六段 | 9 H cases, 18,432 requests, 110,628 independent comparisons PASS |
| Full raw revalidation / 全原始数据复核 | 36 + 12 PASS; five derived sidecars match original byte for byte |
| Original Actions report replay / 原始报告重建 | 24 files byte-identical using measured generator |
| Current base report replay / 当前基础报告重建 | 28 files byte-identical using final offline generator |
| Actual browser rendering / 实际浏览器渲染 | 8/8 PASS; Chinese/English previews visually reviewed, standalone SVG XML validated |

The five ordinary-task skips are explicitly listed in [JUnit](publication/junit-summary.json); they are not counted as passes. Passing these tests is not a proof of all Raft schedules. This run keeps commit, Apply, term, failure, and durability decisions; it changes result notification/delivery placement only.

五个普通任务跳过记录详见 [JUnit](publication/junit-summary.json)，未算作通过。专用任务的实际执行另有记录。测试通过不等于穷举证明全部 Raft 调度；本次保留提交、Apply、任期、失败和持久化决定，仅改变完成通知及结果派发位置。

## Artifact identity / 原始工件

[Raw artifact 14042313418](https://github.com/smartscity/HyperRaft/actions/runs/43429919913/artifacts/14042313418), 339,806,211 bytes, ZIP CRC PASS for 568 entries.

SHA-256: `9ccff77e0b246bb341b74e79c58cfa04215b40ab94d5513bcae6227e572c1ffe`.

GitHub expiry: 2027-02-11. A complete local archive is retained at `/tmp/hyperraft-delivery-43429919913-ranged.zip`, extracted to `/tmp/hyperraft-delivery-43429919913`. Temporary paths are not permanent archival guarantees. The repository retains qualified summaries, statistics, replay receipts, original Actions report archive, JUnit archive, and compressed job log under the dated evidence directory. No old report was overwritten.

GitHub 工件保留到 2027-02-11；完整本地 ZIP 与解包目录如上。临时目录不代表永久归档。仓库保留资格数据、统计、重建证明、原始 Actions 报告压缩包、JUnit 和压缩日志；未覆盖旧报告。

[Artifact SHA/CRC](publication/archive-validation.json) · [Final run](publication/run.json) · [Gates](publication/gate-results.md) · [Full revalidation](publication/raw-revalidation.json) · [Fixed independent check](publication/independent-fixed.json) · [Diagnostic independent check](publication/independent-diagnostics.json) · [Barrier independent check](publication/independent-barriers.json) · [Original replay](publication/original-report-replay.json) · [Current base replay](publication/publication-base-replay.json) · [Browser render](publication/render-results.json)

## Reproduce / 复现

From this repository, after extracting the raw ZIP into `RAW`:

```sh
python3 -B scripts/benchmark/normal_delivery_stages.py validate --output "$RAW/measurement" --report "$RAW/revalidated"
python3 -B scripts/benchmark/normal_delivery_stages.py validate-cold --output "$RAW/cold" --report "$RAW/revalidated"
python3 -B scripts/benchmark/normal_delivery_review.py --measurement "$RAW/measurement" --cold-summary "$RAW/revalidated/single-summary.json" --output /path/to/new-report
```

These commands only read/reduce existing measurements. They do not run Java workloads. Base-report regeneration excludes this publication audit, exported Mermaid SVGs, screenshots, and added publication/image links. The original 24-file replay and current 28-file base replay are different checks; we do not claim the enhanced publication is byte-identical to the original Actions report.

上述命令只复算已有数据，不执行新 Java 负载。基础报告重建不包含本验收页、Mermaid SVG 导出、截图及最终添加的验收/图片链接。原始 24 文件与当前 28 文件重建是两项独立检查，不能说增强后的整份交付与原始报告逐字节相同。

The retained [browser renderer](publication/render.cjs) uses Mermaid 11.17.2 and Playwright 1.63.0. Set `REPORT_NODE_MODULES` to their installed `node_modules`, then call it with the generated report and a separate empty output directory. Copy only Mermaid-derived SVG exports back; original static SVG sources remain unchanged. The render receipt predates one prose-only clarification of the State handoff boundary; all eight figure inputs and outputs remain unchanged.

[浏览器脚本](publication/render.cjs) 使用 Mermaid 11.17.2、Playwright 1.63.0。设置 `REPORT_NODE_MODULES` 后传入报告和独立空输出目录。仅将 Mermaid 导出的 SVG 复制回去，保留静态 SVG 源文件。渲染凭证生成后仅澄清了一处 State 交接边界文字，八张图的输入输出均未变化。

## Source-level mechanism / 源码机制

[ApplyGroup](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java) publishes each completed entry before the next business Apply. [ApplyProgressPublication](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyProgressPublication.java) explains per-entry snapshot/time-format work. [WriteResultStripe](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) retires up to eight examined receipts before delivery, retaining 64 per selected Group/16 selections and callback execution outside its monitor. [JRaft adapter](https://github.com/smartscity/HyperRaft/blob/044d6ce9412a59d603031fadb1d6715c646f6bd3/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountStateMachine.java) returns the real encoded account result from the current entry's FSM path.

上述源码解释新增逐条成本、分块派发与 JRaft 当前适配器路径，不证明每段跨引擎差额的全部归因。剩余 UNKNOWN 和下一轮候选方案保留在两份报告中。

[中文报告](README.zh-CN.md) · [English report](README.en.md)
