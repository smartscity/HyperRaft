"""Measured conclusions for the pinned 2026-11-13 two-change experiment."""

def lines(fixed, stages, barriers, waits, children, physical, zh):
    pick = lambda a,b: a if zh else b
    d,a,b,j = ('H_BEFORE','H_S1','H_AFTER','JRAFT')
    f,h = fixed['fixed-default'],fixed['fixed-history']
    # This narrative is deliberately tied to observed directions, not reused as
    # an unconditional success claim for a later run.
    assert f[a]['latency']['meanMs'] < f[d]['latency']['meanMs'] < f[b]['latency']['meanMs']
    assert h[d]['latency']['meanMs'] < h[a]['latency']['meanMs'] < h[b]['latency']['meanMs']
    delta = lambda x,y: (y/x-1)*100
    result = [pick('### 先说结论：两道门槛缩短了，但整条路径没有优化成功',
                   '### Verdict: shorter barriers, but the whole path did not improve'), '',
              pick('正确性门禁与 Benchmark 数据资格 PASS；性能采用结论是 **未通过**。B 是当前试验分支的已测实现，不是推荐替换基线的发布版本。A 只有默认负载收益，history 三次均退步；B 不能因局部清理后等待降低而宣称成功。旧代码和旧报告保留，本轮不自动追加改造或计时。',
                   'Correctness gates and Benchmark qualification PASS; performance adoption is **NOT ACCEPTED**. B is the measured implementation on the experiment branch, not a recommended baseline replacement or release. A benefits default work but regresses all three history trials. B cannot be accepted solely because retired-to-delivery shrinks. Old code/reports remain; no additional change or timed run is implied.'), '',
              '| '+pick('相邻改动 / 负载','Adjacent change / workload')+' | Mean Δ | P99 Δ | CPU/request Δ | Heap/request Δ | '+pick('重复方向（Mean / P99）','Trial direction (Mean / P99)')+' |',
              '|---|---:|---:|---:|---:|---|']
    for before,after,kind,direction in [(d,a,'fixed-default',pick('2降1升 / 2降1升','2 lower, 1 higher / same')),
         (d,a,'fixed-history',pick('3升 / 3升','3 higher / 3 higher')),
         (a,b,'fixed-default',pick('1降2升 / 1降2升','1 lower, 2 higher / same')),
         (a,b,'fixed-history',pick('1降2升 / 1降2升','1 lower, 2 higher / same'))]:
        x,y=fixed[kind][before],fixed[kind][after]
        changes=[delta(x['latency']['meanMs'],y['latency']['meanMs']),delta(x['latency']['p99Ms'],y['latency']['p99Ms']),
                 delta(x['cpuMsPerRequest'],y['cpuMsPerRequest']),delta(x['allocatedKiBPerRequest'],y['allocatedKiBPerRequest'])]
        result.append('| '+before+' → '+after+' / '+kind+' | '+' | '.join(f'{v:+.2f}%' for v in changes)+' | '+direction+' |')
    result += ['',pick('history 的 B 合并 P99 下降，仍有 2/3 次单独 P99 上升；合并原始请求的分位数不是三次分位数的平均。少量重复和共享主机不支持永久排除某种设计。',
                        'B history pooled P99 falls although 2/3 individual P99 values rise. A pooled raw-request quantile is not an average of trial quantiles. Three hosted repetitions do not permanently rule out a design.'), '',
               pick('**第一步做对了什么。** 索引已可见到通知开始从 ', '**What A fixes.** Visible-index to notification falls from ')+
               f'{barriers[d]["visibleToNotification"]["meanMs"]:.3f} → {barriers[a]["visibleToNotification"]["meanMs"]:.3f} ms'+
               pick('。窗口里的“后续完整 Apply”从 2.039 ms 变成 0，已测 6144 条请求都不再等后面的业务 Apply；通知也不再排在前面请求的批尾通知之后。这直接验证了第一道门槛已经解除。',
                    '. Observed later complete Apply falls from 2.039 ms to zero: none of the 6144 measured A requests waits for later business Apply in this interval. Earlier batch-tail notifications also disappear. This directly verifies removal of the first barrier.'), '',
               pick('**为什么全程没有跟着降。** 在同一诊断总体中，第 5 项省了 11.002 ms，第 12 项却增加 11.497 ms，其中提交已通知 State、等待本笔业务开始的时间从 3.801 增至 15.716 ms。也就是说，许多请求从“自己做完后等别人”变成“还没轮到自己做，就在前面等”。A 把进度发布和通知放进逐条 Apply 的串行循环；每笔发布都会构造管理快照并格式化时间。这是源码确认的新逐条成本，不能说只是调度慢；但尚未独立量出它对全部 11.497 ms 的贡献。',
                    '**Why E2E does not follow.** In the same diagnostic population, position 5 saves 11.002 ms while 12 grows by 11.497 ms. State handoff/preceding-entry wait rises from 3.801 to 15.716 ms. Much waiting now occurs before a request starts business work rather than after its own work finishes. A places progress publication and notification in the per-entry serial Apply loop; each publication constructs an administrative snapshot and formats a timestamp. This added per-entry work is source-confirmed, not merely a claim of slow scheduling; its exclusive share of the full 11.497 ms remains unmeasured.'), '',
               pick('**第二步做对了什么、又损失在哪里。** 清理完到派发从 0.941 降至 0.535 ms，省 0.406 ms；但通知到响应决定从 1.169 增至 2.358 ms，多等 1.189 ms，导致第 5 项反而从 2.761 增至 3.586 ms。清理 worker 仍负责执行回调：它提前派发一小批时，后面的收条还没被处理。新增等待中，同 worker 的其他清理和先前回调合计多约 0.206 ms，剩余增加约 0.983 ms 仍未归因，不能全归为回调或抢锁。',
                    '**What B fixes and loses.** Retired-to-delivery falls from 0.941 to 0.535 ms, saving 0.406 ms. Notification-to-decision rises from 1.169 to 2.358 ms, adding 1.189 ms; position 5 therefore regresses from 2.761 to 3.586 ms. The retirement worker still executes callbacks: while it delivers a chunk, later receipts remain unprocessed. Other cleanup and preceding callbacks on that worker explain about 0.206 ms of additional observed overlap; about 0.983 ms of additional remainder is still unattributed. It is not all proven callback or lock time.'), '',
               pick('### 额外代价：不是同样的工作更早返回那么简单', '### Additional cost: earlier replies change subsequent work'), '',
               '| Workload | Variant | Leader entries | '+pick('实际追加批数','Append batches')+' | '+pick('平均条/批','Entries/batch')+' | DATA forces | METADATA forces |',
               '|---|---|---:|---:|---:|---:|---:|']
    for kind in ('fixed-default','fixed-history'):
        for v in (d,a,b):
            x=physical['pooled'][kind][v]['physicalTotal']['stableLeader']
            assert x['appendEntries']==12288
            result.append(f'| {kind} | {v} | {x["appendEntries"]:.0f} | {x["appendBatches"]:.0f} | {x["appendEntries"]/x["appendBatches"]:.3f} | {x["dataForces"]:.0f} | {x["metadataForces"]:.0f} |')
    result += ['',pick('同样 12288 笔默认请求，A 的 Leader 追加批数从 938 增至 1549，平均批量从 13.100 降到 7.933；history 也从 887 增至 1390 批。更早逐条回包会改变闭环驱动补充请求的节奏，真实小批次变多已经测到；“具体多少差额由此引起”仍不是独占归因。B 比 A 的批数略少，但 CPU 和默认全程反而更差，不能再用“批数多”解释所有退步。',
                        'For the same 12288 default requests, A increases leader append batches from 938 to 1549 and reduces mean batch size from 13.100 to 7.933. History also rises from 887 to 1390 batches. Earlier per-entry replies change closed-loop replenishment cadence; smaller realized batches are measured, while their exclusive latency contribution is not isolated. B has slightly fewer batches than A but worse CPU and default E2E, so batch count alone cannot explain every regression.'), '',
               pick('这些数来自独立节点的前后采样差，Leader 的记录覆盖恰为 12288 条。三节点采样不是同时进行：B/default 有一个 Follower 多统计 1 条，故不声称三节点数据精确等于请求总体。force 是日志层成功调用计数，不是全主机 fsync 或物理磁盘独占时间。J 没有等价原生计数，N/A；堆分配不含 direct/native。',
                    'These are before/after node scrape deltas; leader coverage is exactly 12288 entries. Scrapes across replicas are sequential: B/default includes one extra follower entry, so three-node counts are not claimed to equal the exact request population. Force counts describe successful log-layer calls, not all host fsync or exclusive device service. J native physical counters are N/A; heap excludes direct/native memory.'), '',
               '[Physical counters](physical-counters.json) · [Trial directions](stage-increments.json) · [Exclusive wait details](delivery-wait-detail.json)', '',
               pick('### JRaft 为什么仍快，下一步具体改什么', '### Why JRaft remains faster and concrete next steps'), '',
               pick('本轮 JRaft 适配器在当前请求业务 Apply 和结果编码完成后，直接完成该请求的 Future，再进入下一条。它确实返回同一个账户结果；没有 H 的逐笔管理快照发布、独立收条清理和跨线程结果派发链。H 保留回调隔离有正确性和资源隔离价值，但这部分功能成本仍在；不能通过“让任意用户回调在 State 上执行”来偷掉比较中的成本。J 的完整第 5 项为 0.067 ms，B 为 3.586 ms，二者差额不是磁盘或网络优化能直接解决的。',
                    'The pinned JRaft adapter completes the current request Future after business Apply and result encoding, before advancing to the next entry. It returns the same account result. It has no equivalent H per-entry administrative publication, receipt-retirement pipeline and separate result-worker handoff. H callback isolation has correctness/resource-isolation value but costs work; moving arbitrary user callbacks onto State would change the contract. J position 5 is 0.067 ms versus B 3.586 ms, a gap disk/network optimization cannot directly remove.'), '',
               pick('1. **先减逐条发布的成本，保留逐条完成语义。** 把管理显示所需的时间字符串格式化移到读取快照时；发布保留不可变索引、状态、版本和原始时间，保证回调看到的 appliedIndex 仍已发布。单独验证 State 串行工作、12.4、CPU/分配与 history 全程；这一步尚未实施。',
                    '1. **Reduce per-entry publication cost while retaining per-entry completion.** Move administrative timestamp formatting to snapshot reads; publish immutable index, status, revision and raw time so callbacks still observe published applied progress. Independently validate State serial work, 12.4, CPU/allocation and history E2E. NOT IMPLEMENTED.'),
               pick('2. **解决提前回包后的小批次。** 在接纳/存储已有有界机制内合并可一起写的日志，不重新把已 Apply 的请求扣到整批结束。按同样成功请求数看实际批量、force 次数及低负载 P99，保持索引、term 和同步持久化；尚未运行。',
                    '2. **Address smaller batches after earlier replies.** Coalesce eligible log work within existing bounded admission/storage mechanisms rather than delaying completed requests to a batch tail again. Validate realized batch size, force counts and low-load P99 with identical successful work; preserve indices, terms and sync durability. NOT RUN.'),
               pick('3. **B 暂不作为性能改进采用。** 不再靠把 8 改成另一个数字解决。先补齐 ready 信号产生、stripe 已调度、worker 开始、Group 被选中、收条被取走五个关联点，拆掉剩余约 2.052 ms 的“通知到决定”未归因时间。若证实回调阻塞收条决定，再评审使用已有共享执行资源的有界派发分离，保留回调顺序、关闭/失败和 exactly-once；不新建每 Group 线程。',
                    '3. **Do not adopt B as a performance improvement yet.** Changing chunk size eight is insufficient. Correlate ready signal, stripe scheduling, worker start, Group selection and receipt dequeue to explain the remaining roughly 2.052 ms before decision. If callbacks block decisions, review bounded dispatch separation using existing shared resources, preserving callback order, close/failure and exactly-once ownership; no per-Group thread.'), '',
               pick('以上是下一轮候选方案，不是本轮已经实现或已验证的收益。', 'These are next-iteration candidates, not changes or measured gains delivered in this run.'), '']
    return result
