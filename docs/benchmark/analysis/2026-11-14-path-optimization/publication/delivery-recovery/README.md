# Evidence delivery recovery / 原始数据导出恢复

This directory qualifies evidence transport, not HyperRaft performance. The first
measurement attempt lost its artifact export to GitHub's storage quota; its
[failure record](../remote-attempt-1/README.md) remains unchanged.

本目录验证的是“测完的数据能否完整取回”，不是性能成绩。首轮因 GitHub 工件
存储额度已满而导出失败，失败记录及旧报告均保留。

## Local verification / 本地验证

- **PASS:** 236 Python tests, including 14 archive regression tests.
  [Final test output](python-bom-tests.log.gz). The preceding
  [234-test run](python-tests.log.gz) is retained separately.
- **PASS:** a synthetic one-MiB payload roundtrip through the final preset-1
  encoder/decoder. [Receipt](local-synthetic-roundtrip.json).
- **PASS — OLD_FIXTURE_ONLY:** all 492 selected historical files restored with
  exact hashes. Original steady and cold validators passed; all five regenerated
  analysis JSON files were byte-identical to the historical originals.
  [Complete receipt](old-fixture-roundtrip.json).

236 项 Python 检查通过，其中包含 14 项归档回归检查。历史数据的 492 个文件完整
恢复，原始持续负载和冷首笔校验程序全部通过，五份复算 JSON 与旧原包逐字节一致。
这些结果只证明备份工具可用，不能作为本次优化的新 Benchmark 数据。

The actual GitHub preflight exposed UTF-8 BOM markers at log-block boundaries.
The decoder now accepts one BOM only immediately before a valid timestamp;
markers inside frames or without that timestamp are still rejected. The raw
download is not rewritten, and all frame/archive/file checks remain mandatory.

真实 GitHub 预检发现，日志分块边界可能带有 UTF-8 标记。解码器只允许它出现在
合法时间戳之前；帧内部或没有合法时间戳的标记仍会被拒绝。下载原文不改写，分块、
归档和文件摘要校验全部保留。

**Remote delivery PASS:** [Actions 43475416994](https://github.com/smartscity/HyperRaft/actions/runs/43475416994)
skipped the complete build/measurement job. The unmodified 293,697,425-byte job log
restored all 17,760 chunks and four files. The recovered 192-MiB synthetic payload
matched both its receipt and an independently regenerated hash. This run executed
zero timed cases. [Detailed evidence](remote-preflight/README.md).

**真实远端导出通过：**整个构建/测量任务已跳过。未改写的完整日志为 293,697,425 字节，
17,760 个分块和四个文件全部恢复；192 MiB 合成内容同时匹配记录中的摘要和独立重新
生成的摘要。本次预检没有执行任何计时案例。

## Restore a complete job log / 从完整日志恢复

Download the **raw job log** using the GitHub jobs/logs endpoint, preserving the
original text and timestamps. UI excerpts and `gh run view --log` add display
formatting and are not the input contract. Then run from the repository root:

下载 GitHub jobs/logs 接口提供的完整原始日志，保留原文和时间戳；不要复制网页
片段或带额外显示前缀的日志。随后在仓库根目录执行：

```sh
python3 -B scripts/benchmark/evidence_log_archive.py restore \
  --log /path/to/job.log --output /path/to/new-raw-directory
python3 -B scripts/benchmark/normal_path_optimization.py validate \
  --output /path/to/new-raw-directory/measurement --report /path/to/new-analysis
python3 -B scripts/benchmark/normal_path_optimization.py validate-cold \
  --output /path/to/new-raw-directory/cold --report /path/to/new-analysis
```

Restoration requires a new destination. It verifies session identity, ordered
frames, lengths, complete END, archive SHA and every file against the original
manifests. A green upload or log-emission step alone is not recovery acceptance.
The two numerical validators remain unchanged and must pass independently.

目标目录必须尚不存在。恢复会核对会话、分块顺序、长度、结束标记、整体摘要及
原始清单中每个文件的摘要。远端步骤变绿不等于数据已完整取回；数值校验仍需单独通过。

All measurement/cold files in the original manifests are retained, including
JFR, process logs and lifecycle evidence. The log backup also retains selected
analysis and provenance/JUnit files; it excludes auxiliary compatibility/native
fixture recordings. It is not a byte-identical copy of the entire original
upload directory. Full measurement/cold manifests are never weakened or rewritten.

日志备份完整保留测量与冷首笔清单中的文件，包括 JFR、进程日志和生命周期记录；
同时保留分析文件、环境记录和 JUnit。辅助正确性 fixture 的大型录制文件不在此
备份范围，因此它不等同于整个上传目录的逐字节副本。两份原始测量清单保持不变。
