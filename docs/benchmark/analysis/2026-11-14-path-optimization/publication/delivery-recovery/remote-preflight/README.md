# Real Actions log-delivery preflight / 真实 Actions 日志导出预检

**PASS — synthetic delivery and restoration only; timed Benchmark cases: 0.**

**通过：只验证合成数据导出和恢复，计时 Benchmark 案例为 0。**

[Run 43475416994](https://github.com/smartscity/HyperRaft/actions/runs/43475416994) used source `98e738719b12fa5b3a97365c93335467ad45826e`. `verify-evidence-delivery` succeeded; the main `verify-and-measure` job was **SKIPPED**. Its timed-request rejection step succeeded, and the restored request records `timedCases: 0`.

运行使用上述源码，专用导出任务成功，主构建与测量任务明确为 **SKIPPED**。禁止计时的检查成功；恢复后的请求也记录 `timedCases: 0`。

| Independently checked evidence / 独立核查 | Result / 结果 |
|---|---|
| Complete raw job log / 完整原始日志 | 293,697,425 bytes; matches HEAD Content-Length |
| Range identity / 分段身份 | 36 joined parts; 206, Content-Range, length, ETag and If-Match checked |
| Log SHA-256 / 日志摘要 | `3a23235685a94a96a00ca9a27c6500efcd816917eccf5d8c4b5395c39a567b90` |
| Transport / 传输帧 | 17,760 continuous chunks, every chunk digest, exactly one END |
| Compressed archive / 压缩归档 | 218,229,552 bytes; SHA-256 `7fc5b9964b22220b692b8736980301fee5ed2c3dfda5934d1614c5ef4142dcf6` |
| Restored evidence / 恢复文件 | All 4 file lengths/hashes and original population manifest PASS |
| Decoded payload / 解码后实际载荷 | **201,326,592 bytes = 192 MiB** |
| Payload SHA-256 / 载荷摘要 | `2df1412b2608f9a936546afb514b01fcdd3f88ac96b0f0f2eea29c6a4f59d586` |
| Payload check / 载荷核查 | Matches restored receipt and an independent deterministic regeneration |
| Run/source / 运行与源码 | Restored receipt matches the actual run and source |

The first restoration attempt **FAILED** because GitHub inserted 140 UTF-8 BOMs before timestamps at concatenated log-block boundaries. That failure is preserved. The decoder was minimally corrected to accept one BOM immediately before a valid GitHub timestamp; the emit function is unchanged. The same original log, without editing or rerunning Actions, then restored successfully. Its corrected decoder SHA-256 is `25b27939ce16fc17a007570de70cd7f82c6a41a378c049c8f46cbab087ba1554`.

第一次恢复确实 **失败**：GitHub 拼接日志块时，在 140 个时间戳前插入了 UTF-8 BOM。这里保留失败证据。解码器仅增加“单个 BOM 后紧接合法 GitHub 时间戳”的兼容处理，编码函数未改。随后直接用同一份未修改原始日志恢复通过；没有重跑 Actions。修正后的解码器摘要见上。

The first slow single-stream download was stopped and retained as a partial file. Completed checked ranges were retained while adding signed-URL renewal with source identity checks. Two individual ranges required a read retry after timeout; this was download recovery, not another workload execution. Signed URLs and credentials are absent from these published files.

最初较慢的单流下载已停止并保留 partial；已核查的分段被保留，随后补齐了临时下载地址续签时的身份检查。两个分段因超时重新读取，这只是恢复下载，不是再次执行业务负载。本目录不含临时签名地址或凭据。

Large log, part files and restored synthetic payload remain only under `/tmp/hyperraft-evidence-delivery-preflight-43475416994/`; no large payload is added to Git. This transport preflight does **not** restore the lost first timed run and does **not** establish the 2× performance target.

大日志、分段及恢复后的合成载荷只留在上述 `/tmp` 目录，没有加入 Git。本预检不能找回第一次计时执行丢失的工件，也不能证明达到 2 倍性能目标。

[Verification](verification.json) · [Run](run.json) · [Jobs](jobs.json) · [Steps](steps.json) · [Download](range-download.json) · [Restoration](restore.json) · [Initial failure](initial-restore-failure.json) · [Decoder change](decoder-change.diff) · [Original manifest](original-manifest.json) · [Synthetic receipt](synthetic-receipt.json) · [Synthetic request](synthetic-request.json) · [Checksums](evidence-manifest.json)
