#!/usr/bin/env python3
"""Evidence-bound bilingual overview and twelve-position pipeline review."""
import argparse
import json
from pathlib import Path
from xml.sax.saxutils import escape
from normal_stage_analysis import STAGES
from normal_repeated_analysis import distribution
from normal_five_report import ZH, resource_icon

VARIANTS = ('H_BEFORE', 'H_AFTER', 'JRAFT')
NOTES = [
('请求进入队列后，等协议线程接走、检查任期并预留日志索引。当前 H 已能连续接纳多批；J 的结束标记在日志管理器入口，比 H 更早，不能把全部差额解释为队列慢。下一步把入口驻留和线程实际处理分别关联；本轮已实现有界推进，未证明增加轮次预算一定更好。',
 'Requests wait for the protocol owner to admit them and reserve indices. H now admits multiple batches; J ends this span earlier, at the log-manager entry. The entire gap is not queue delay. Correlate residence with owner execution next; bounded progress is implemented, but a larger budget is not proven better.'),
('这是第 9 与第 12 项的总区间，不是另一个工作步骤。两者的均值可按同一请求分区解释，不能与第 2 项再次相加；优化要落到发送前、ACK、提交持久化和 State 交接。',
 'This is the container for positions 9 and 12, not extra work. Follow their per-request partitions; do not add position 2 again. Improvements belong to pre-send work, ACK, commit persistence and State handoff.'),
('两边执行相同的账户计算。流水线改造没有改变业务算法；此处差异可能受运行线程、缓存、JIT 和分配影响，单凭墙钟不能确认其中一种。下一步看完整调用 CPU 与分配证据，不应把计算移到提交之前来改变普通写入语义。',
 'Both run the same account computation. Pipeline changes do not alter it. Thread context, caches, JIT and allocation may affect wall time; none is uniquely established by this span. Examine complete-call CPU/allocation without moving ordinary-write computation before commit.'),
('把本次计算结果安装成内存状态。两边业务数据相同；这是短内存操作，长尾需要同线程停顿证据。先确认是否有可重复的复制或分配热点，再改数据结构；本轮没有替换业务模型。',
 'Install the computed in-memory state. Both use the same data model. Tail attribution requires same-thread pause evidence. Optimize repeated copying/allocation only after observing it; this change does not substitute a simpler workload.'),
('两边都返回真实业务结果。H 由 Apply 完成通知固定结果分区，清理收条后派发；J 由状态机回调完成 Future。H 多了独立线程交接与收条管理，避免业务回调阻塞 State，但仍可能排队。当前已移除提交/Apply 轮询、全局结果锁和线性 deadline 删除；下一步依据 5.3/5.5/5.6 判断是线程等待还是清理工作，不能直接删除失败与超时检查。',
 'Both return actual business results. H notifies a fixed result stripe after Apply, retires its receipt and dispatches completion; J completes a future from the FSM callback. H isolates callbacks from State but adds a handoff and receipt work. Polling, the global result lock and linear deadline removal are gone. Use 5.3/5.5/5.6 to distinguish queueing from cleanup; retain failure/deadline checks.'),
('日志已接纳，到存储线程真正开始写之间的准备与等待。两边都有存储队列和合批。H 已用自主消费者，并在有界接纳结束后启动空闲消费者；仍须等待队首任务。对照物理写入批大小、队列深度和磁盘服务时间，不能把这段全部说成线程池开销。',
 'Preparation and waiting between admission and I/O start. Both queue and batch disk work. H has an autonomous consumer, with idle startup deferred through bounded admission, but still waits behind earlier tasks. Compare physical batch sizes, queue depth and disk service; this is not exclusively executor overhead.'),
('H 先同步日志数据，再同步恢复所需的元数据记录；J 用同步 RocksDB WriteBatch。H 新增活跃文件句柄复用和追加式元数据日志，日常更新不再逐次替换文件并同步目录，检查点仍会做。结构性工作减少已由源码确认，贡献多少须看本轮实测，不能由总收益倒推。下一步对照 force 次数、批大小及检查点尾部。',
 'H forces log data and then recovery metadata; J uses synchronous RocksDB WriteBatch. H now reuses the active channel and appends metadata journal records, avoiding replacement/directory force on ordinary updates; checkpoints retain that work. The operation reduction is source-confirmed, its individual latency share is not. Compare force counts, batches and checkpoint tails next.'),
('这不是纯网络 RTT：包含发送、Follower 排队、落盘、回 ACK 和 Leader 处理。两边都等持久化确认。先看子步骤定位最大的等待，不能看到网络图标就怪网络；本轮存储改造也影响 Follower，需把网络残余与对端存储分开解释。',
 'This is not pure network RTT: it includes send, follower queue/persistence, ACK return and leader handling. Both require durable acknowledgements. Locate the largest child span rather than blaming the network icon. Storage changes also affect followers; separate their service from transport residuals.'),
('接纳后，先准备并发送，再收 ACK，最后满足本地持久化和多数派条件才派发提交。当前 H 已能复制尚未本地落盘的已接纳内存日志，早到 ACK 可以释放发送窗口，但不能提前提交。J 也从内存日志复制。剩余差距要看发送前分解和本地落盘/ACK 都齐全后的派发等待；旧的“必须等本地落盘才发送”解释已不适用。',
 'Admission through send, ACK and commit dispatch. H now replicates accepted memory before local persistence; early ACKs free the send window but cannot bypass durable commit qualification. J also replicates memory logs. Inspect pre-send partitions and delay after both durability and ACK. The old explanation that H must persist before sending no longer applies.'),
('H 的提交记录排在同一有序存储队列，不能越过依赖的日志写入；J 普通路径没有等价的独立提交位置写盘任务，因此是 N/A。可研究有界合并提交位置更新，但需独立验证恢复边界；本轮没有删除该持久化约定。',
 'H commit records wait in the ordered storage queue and cannot overtake dependent appends. J has no equivalent standalone commit-index task: N/A. Bounded coalescing is a candidate requiring recovery validation; this change retains the persistence contract.'),
('H 把已提交位置同步到元数据日志后才允许 Apply。J 没有这一独立持久化步骤。新日志减少了文件替换和目录同步，但仍有一次同步写；这是持久性约定带来的真实额外工作，不能用 N/A 当作漏测零值，也不能随意关同步。',
 'H forces committed progress before Apply; J has no separate equivalent. The journal removes ordinary replacement and directory force but retains synchronous publication. This extra work follows H recovery semantics; N/A is not missing zero, and disabling sync is not a valid optimization.'),
('H 包括 10、11、协议线程收取完成结果、通知 State 及 State 队列等待；J 是提交通知进入 FSM、取日志与前面请求执行。H 已改为发布后主动唤醒 State，并有界收取完成回执；不能把整段叫磁盘时间。下一步分别比较落盘后收取和 State 排队，保留当前请求计算在第 3 项。',
 'H includes 10/11, owner collection, State notification and queueing; J includes FSM notification, log retrieval and preceding work. H now actively wakes State and collects a bounded completion prefix. This whole span is not disk time. Compare post-durability collection and State queueing; current-request computation remains position 3.')]


def fmt(v):
    return 'N/A' if v is None else f'{v:.3f}'


def gap(a, b):
    if a is None or b is None:
        return 'N/A'
    return f'{a-b:+.3f} ms' + (f' / {(a/b-1)*100:+.2f}%' if b else '')


def complete_path_mean(paths, variant, key):
    """Never label a selected known subset as the full first-ACK population."""
    cohort=paths[variant]
    value=cohort.get(key,{})
    if key.startswith(('phase8.','winnerPersistence.')):
        total=cohort.get('coverage',{}).get('totalRequests',6144)
        if value.get('count') != total:
            return None
    return value.get('meanMs')


def stage_distribution(rows, variant, key):
    """Allow structural JRaft N/A only; missing measured boundaries fail closed."""
    if variant == 'JRAFT' and key in ('commit_queue', 'commit_io'):
        if any(r['stages'].get(key) is not None for r in rows):
            raise ValueError(f'unexpected independent JRaft stage: {key}')
        return None
    if any(key not in r['stages'] or r['stages'][key] is None for r in rows):
        raise ValueError(f'missing required stage: {variant}/{key}')
    return distribution([r['stages'][key] for r in rows])


def pooled(root, summary):
    result = {}
    for variant in VARIANTS:
        rows = []
        for sample in summary['samples']:
            if sample['kind'] == 'diagnostic' and sample['variant'] == variant:
                rows += [json.loads(s) for s in (root/sample['folder']/'request-stages.jsonl').read_text().splitlines()]
        if len(rows) != 6144:
            raise ValueError('incomplete report cohort')
        result[variant] = {key: stage_distribution(rows, variant, key)
                           for key, _, _ in STAGES}
        result[variant]['e2e'] = distribution([sum(r['stages'][k] for k, _, additive in STAGES if additive) for r in rows])
    return result


def overview(output, language, stages):
    zh = language == 'zh-CN'
    order = [1, 6, 7, 8, 9, 10, 11, 12, 3, 4, 5]
    maximum = max(stages[v][STAGES[i-1][0]]['p99Ms'] for v in ('H_AFTER','JRAFT')
                  for i in order if stages[v][STAGES[i-1][0]])
    def text(x, y, content, size=15, color='#24364b'):
        return f'<text x="{x}" y="{y}" font-size="{size}" fill="{color}">{escape(content)}</text>'
    parts = ['<svg xmlns="http://www.w3.org/2000/svg" width="1500" height="1150" viewBox="0 0 1500 1150">',
             '<rect width="1500" height="1150" fill="#f5f7fb"/><g font-family="Arial,PingFang SC,sans-serif">',
             text(30,40,'核心资源位置耗时' if zh else 'Core resource-position latency',26),
             text(30,73,'毫秒；实心 = Mean，细线 = P99；共同线性刻度，包含关系不能相加。' if zh else
                  'Milliseconds; solid = mean, line = P99. Shared linear scale; overlapping containers are not additive.'),
             text(450,112,'HyperRaft · 当前' if zh else 'HyperRaft · current',22), text(970,112,'JRaft',22)]
    resources = ({1:'线程 / 内存',6:'存储排队',7:'磁盘',8:'网络 + 对端磁盘',9:'线程 + 网络 + 磁盘',
                      10:'存储排队',11:'磁盘',12:'磁盘 + 线程',3:'计算 / 内存',4:'内存',5:'线程 / 内存'} if zh else
                     {1:'THREAD / MEMORY',6:'QUEUE',7:'DISK',8:'NETWORK + PEER DISK',9:'THREAD + NETWORK + DISK',
                      10:'QUEUE',11:'DISK',12:'DISK + THREAD',3:'CPU / MEMORY',4:'MEMORY',5:'THREAD / MEMORY'})
    for row,i in enumerate(order):
        y=158+row*80;key,title,_=STAGES[i-1]
        parts += [f'<rect x="20" y="{y-24}" width="1460" height="73" rx="8" fill="white"/>',
                  text(34,y,f'{i}. {ZH[i-1] if zh else title}',14), resource_icon(34,y+9,'disk' if i in (7,11) else 'network' if i in (8,9) else 'cpu' if i in (3,4) else 'memory'), text(60,y+26,resources[i],12)]
        for variant,x,color in [('H_AFTER',450,'#2678c0'),('JRAFT',970,'#bf7a28')]:
            value=stages[variant][key]
            if value is None:
                parts.append(text(x,y,'N/A'));continue
            parts += [text(x,y,f'{value["meanMs"]:.3f} / {value["p99Ms"]:.3f}',16,color),
                f'<rect x="{x}" y="{y+12}" width="{max(.5,450*value["meanMs"]/maximum):.2f}" height="16" fill="{color}"/>',
                f'<path d="M{x} {y+20}H{x+450*value["p99Ms"]/maximum:.2f}m0 -9v18" stroke="{color}" fill="none"/>']
    parts += [text(30,1080,'2 = 9 + 12；8 包含对端写盘；12 包含 10、11。JVM 尾部归因仍需独立证据。' if zh else
                   '2 = 9 + 12; 8 includes follower disk; 12 includes 10/11. JVM tail attribution needs separate evidence.'),'</g></svg>']
    (output/f'overview.{language}.svg').write_text('\n'.join(parts))


def report(root, cold, output):
    summary=json.loads((root/'summary.json').read_text())
    cold_summary=json.loads(cold.read_text())
    stages=pooled(root,summary)
    fixed = {}
    for kind in ('fixed-default', 'fixed-history'):
        fixed[kind] = {}
        for variant in VARIANTS:
            cases = [s for s in summary['samples'] if s['kind'] == kind and s['variant'] == variant]
            drivers = [json.loads((root/s['folder']/'matrix.json').read_text())['driver'] for s in cases]
            values = [r['completedNanos']-r['issuedNanos'] for d in drivers for r in d['rows']]
            fixed[kind][variant] = dict(latency=distribution(values),
                tps=len(values)*1e9/sum(d['elapsedNanos'] for d in drivers))
    output.mkdir(parents=True,exist_ok=True)
    (output/'pooled-stages.json').write_text(json.dumps(stages,indent=2)+'\n')
    (output/'pooled-fixed.json').write_text(json.dumps(fixed,indent=2)+'\n')
    for language,zh in [('zh-CN',True),('en',False)]:
        overview(output,language,stages)
        lines=['# '+('写入流水线：整体与逐步骤对比' if zh else 'Write pipeline: overview and step-by-step comparison'),'']
        lines += [('报告版本：2026-11-12；实际测量时间见原始环境记录。' if zh else 'Report version: 2026-11-12; measured timestamps are retained in raw environment records.'), '',
                  ('下列源版本是实际测量对象；后续报告提交不代表重新测量。完整构建与依赖摘要在原始 receipt.json，测量日期与主机在 environment.json。' if zh else 'The source revisions below are the measured inputs. A later report commit is not a rerun. Complete binary/dependency digests are in receipt.json; measurement timestamps and host provenance are in environment.json.'), '',
                  ('本报告把持续负载与冷首笔分开。旧版与当前版 HyperRaft 及 JRaft 使用同机、同驱动和对齐参数；三副本同 JVM 的共享 Actions 结果不能当成生产容量或 SLA。H_BEFORE 是改造前，H_AFTER 是当前版。两边从嵌入式入口提交同一业务并等待真实结果；复制传输分别为 Aeron 与 Bolt/TCP，差异不是纯 Raft 算法。' if zh else
                  'Sustained load and cold first writes are separate populations. Old/current HyperRaft and JRaft share the runner, harness and aligned settings. Hosted same-JVM three-replica results are not production capacity or an SLA. Both use embedded submission and await real business results; replication uses Aeron versus Bolt/TCP. This is a complete-implementation comparison, not a pure Raft-algorithm comparison.'),'',
                  f"Actions: https://github.com/smartscity/HyperRaft/actions/runs/{summary['workflow']['runId']}",'',
                  f"H before: `{summary['sources']['before']['commit']}`; H current / harness: `{summary['sources']['r5']['commit']}`.",'',
                  ('测量完成：27 组持续负载 + 12 组冷首笔，独立数据校验通过。Actions 的最后一步因报告脚本未识别 JRaft 第 10/11 项 N/A 而失败；本报告由同一份原始数据离线修复生成，没有重跑计时。' if zh else 'Measurement completed: 27 sustained cases and 12 cold writes, with independent validation passed. The last Actions step failed because the report script did not recognize structural JRaft N/A at positions 10/11. This report was repaired offline from the same raw data; timing was not rerun.'), '',
                  '[Evidence / validation](evidence.md) · [Raw stage statistics](pooled-stages.json) · [Raw E2E statistics](pooled-fixed.json)', '',
                  f'[{("本轮结论与优化优先级" if zh else "Findings and optimization priorities")}](findings.{language}.md)', '',
                  '| '+('对齐条件 | 本轮设置' if zh else 'Matched condition | Setting')+' |', '|---|---|',
                  '| '+('拓扑 / 业务' if zh else 'Topology / business')+' | 1 Group, 3 replicas, same JVM; ordinary account writes, actual Apply result |',
                  '| '+('复制窗口 / 批次上限' if zh else 'Replication window / batch cap')+' | W1; 32 entries; 49,152 bytes/RPC |',
                  '| '+('持久性' if zh else 'Durability')+' | H: data + recovery metadata force, commit metadata before Apply; J: sync=true, syncMeta=true |',
                  '| '+('负载 / 重复' if zh else 'Work / repetitions')+' | 4,096 requests, 64 inflight, 512 warmup; 3 trials per variant/workload |',
                  '| '+('历史数据场景' if zh else 'History workload')+' | 4,096 preloaded account operations |',
                  '| '+('诊断' if zh else 'Diagnostics')+' | 2,048 requests/trial, 512 warmup; 6,144 requests/variant |',
                  '| JRaft 1.4.1 | applyBatch=32; pipeline=true; disruptorBufferSize=4096 |', '',
                  '## '+('总览：先看全程' if zh else 'Overview: end-to-end first'),'']
        lines += [('以下是无 Java agent 的固定工作负载结果，保留常规资源观察。每行一个重复，不平均 P99。' if zh else
                  'Fixed-work results without the Java agent, retaining ordinary resource observation. One repetition per row; percentiles are not averaged.'),'',
                  '| Workload | Variant | Trial | TPS | E2E Mean ms | E2E P99 ms |','|---|---|---:|---:|---:|---:|']
        for s in summary['samples']:
            if s['kind']!='diagnostic':
                lines.append(f"| {s['kind']} | {s['variant']} | {s['repetition']} | {s['tps']:.1f} | {s['issueLatency']['meanMs']:.3f} | {s['issueLatency']['p99Ms']:.3f} |")
        lines += ['', ('合并三个重复的原始请求后：' if zh else 'After pooling individual requests across three repetitions:'), '',
                  '| Workload | Variant | Total requests / time TPS | Mean ms | P99 ms | P99.9 ms |',
                  '|---|---|---:|---:|---:|---:|']
        for kind, variants in fixed.items():
            for variant,value in variants.items():
                latency=value['latency']
                lines.append(f"| {kind} | {variant} | {value['tps']:.1f} | {latency['meanMs']:.3f} | {latency['p99Ms']:.3f} | {latency['p999Ms']:.3f} |")
        lines.append('')
        for kind, variants in fixed.items():
            before,after,j=(variants[v] for v in VARIANTS)
            lines.append((f"**{kind}：** 当前 H 对比旧 H：Mean {gap(after['latency']['meanMs'],before['latency']['meanMs'])}，P99 {gap(after['latency']['p99Ms'],before['latency']['p99Ms'])}；对比 J：Mean {gap(after['latency']['meanMs'],j['latency']['meanMs'])}，P99 {gap(after['latency']['p99Ms'],j['latency']['p99Ms'])}。负数表示耗时减少。" if zh else
                          f"**{kind}:** Current H versus old H: mean {gap(after['latency']['meanMs'],before['latency']['meanMs'])}, P99 {gap(after['latency']['p99Ms'],before['latency']['p99Ms'])}; versus J: mean {gap(after['latency']['meanMs'],j['latency']['meanMs'])}, P99 {gap(after['latency']['p99Ms'],j['latency']['p99Ms'])}. Negative means lower latency."))
            lines.append('')
        lines += ['', '## '+('总览：核心资源位置' if zh else 'Overview: core resource positions'),'',
                  f'![{("核心位置左右对照" if zh else "Side-by-side core positions")}](overview.{language}.svg)','',
                  ('下图与逐项表来自诊断队列：每个版本 3 × 2048 条请求，分位数从原始请求重新计算。它含探针成本，不能直接替代上面的无 agent 全程数据。第 2 = 9 + 12；第 9 内含第 8，且与 6、7 重叠；第 12 包含 10、11。' if zh else
                   'The chart and detailed tables use diagnostic cohorts: 3 × 2048 requests per variant, with quantiles recomputed from individual requests. Probe overhead is included; these do not replace agent-free E2E. Position 2 = 9 + 12; 9 contains 8 and overlaps 6/7; 12 contains 10/11.'),'',
                  '| Diagnostic E2E | Mean ms | P99 ms |','|---|---:|---:|']
        for v in VARIANTS:
            value=stages[v]['e2e'];lines.append(f'| {v} | {value["meanMs"]:.3f} | {value["p99Ms"]:.3f} |')
        lines += ['', '```mermaid','flowchart LR','  subgraph H[HyperRaft]','    direction TB',
                  '    H1["1 Queue / admission"] --> H9["9 Send + durable quorum"] --> H12["12 Commit persistence + State handoff"] --> H3["3 Compute"] --> H4["4 Install"] --> H5["5 Result stripe / callback"]',
                  '    H9 -. "includes" .-> H8["8 Network + follower disk + ACK"]',
                  '    H9 -. "overlaps send" .-> H6["6 Storage queue"] --> H7["7 Local log persistence"]',
                  '    H12 -. "includes" .-> H10["10 Commit queue"] --> H11["11 Metadata force"]','  end',
                  '  subgraph J[JRaft]','    direction TB',
                  '    J1["1 Apply queue"] --> J9["9 Memory replication + durable quorum"] --> J12["12 FSM queue"] --> J3["3 Compute"] --> J4["4 Install"] --> J5["5 Callback"]',
                  '    J9 -. "includes" .-> J8["8 Network + follower disk + ACK"]',
                  '    J9 -. "overlaps send" .-> J6["6 Storage queue"] --> J7["7 Local log persistence"]','  end','  H ~~~ J','```','',
                  f'[{("流程图 SVG" if zh else "Flow SVG")}](flow.{language}.svg)', '',
                  '## '+('分项：哪里好、哪里慢，以及下一步' if zh else 'Each position: gains, gaps and next steps'),'']
        source_paths = [
            'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java',
            'scripts/benchmark/normal_stage_analysis.py',
            'hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java',
            'hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java',
            'hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java',
            'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java',
            'hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogMetadataJournal.java',
            'hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/PeerReplicationProbe.java',
            'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java',
            'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java',
            'hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java',
            'hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java']
        for i,(key,title,_) in enumerate(STAGES,1):
            before,after,j=(stages[v][key] for v in VARIANTS)
            means=[v['meanMs'] if v else None for v in (before,after,j)]
            if i in (3, 4):
                cause = ('**根因状态：UNKNOWN。** 业务算法一致；当前墙钟证据不能确认差额来自缓存、分配、JIT 还是线程停顿。' if zh else '**Cause status: UNKNOWN.** The business algorithm is shared; wall time alone does not distinguish caches, allocation, JIT or thread pauses.')
            elif i in (10, 11):
                cause = ('**根因状态：结构差异已确认。** H 的独立提交持久化约定增加了这项工作；J 无同名独立步骤，没有可直接相减的同口径值。' if zh else '**Cause status: confirmed structural difference.** H independently persists commit progress; J has no equivalent standalone stage, so a directly comparable subtraction is unavailable.')
            elif i == 2:
                cause = ('**根因状态：计时包含关系已确认。** 此项覆盖 9 和 12，本身不是另一项执行开销。' if zh else '**Cause status: confirmed timing containment.** This span covers 9 and 12; it is not additional execution cost.')
            else:
                cause = ('**根因状态：部分确认。** 上述执行机制可从源码确认，跨引擎差额中各机制的独立贡献尚未隔离。' if zh else '**Cause status: partially confirmed.** The mechanism is visible in source; its independent contribution to the cross-engine gap is not isolated.')
            lines += [f'### {i}. {ZH[i-1] if zh else title}','',
                      '| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |',
                      '|---:|---:|---:|---:|---:|---:|',
                      '| '+' | '.join([f'{v["meanMs"]:.3f} / {v["p99Ms"]:.3f}' if v else 'N/A' for v in (before,after,j)]+[gap(means[1],means[2]),gap(after['p99Ms'], j['p99Ms'] if j else None),gap(means[1],means[0])])+' |','',
                      NOTES[i-1][0 if zh else 1],'',
                      cause, '',
                      f"[{('源码位置' if zh else 'Source owner')}](https://github.com/smartscity/HyperRaft/blob/{summary['sources']['r5']['commit']}/{source_paths[i-1]}) · [raw stage statistics](pooled-stages.json) · `{key}`", '',
                      ('**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。' if zh else
                       '**Evidence boundary.** Values are measured here; mechanisms are from current source. This combined change has no component ablation. Earlier wakeup/lock experiments do not directly transfer to the new pipeline. Unisolated candidates remain NOT_RUN.'),'']
        lines += ['## '+('持续负载子步骤：第 1 项' if zh else 'Sustained children: position 1'), '',
                  ('下列四段按请求先后顺序分割第 1 项，不包含接纳后的存储和复制。每行一个重复的 Mean / P99；不能相加 P99。J 没有这组 H 专用边界，不能以 0 代替。' if zh else 'These four sequential spans partition position 1 and exclude storage/replication after admission. Each row is a trial mean/P99; never add P99s. J lacks these H-specific boundaries; it is not zero.'), '',
                  '| Variant | Trial | '+('子步骤 | Mean / P99 ms' if zh else 'Child | Mean / P99 ms')+' |', '|---|---:|---|---:|']
        admission_labels = {
            'driverToRuntime': ('1.1 调用驱动到运行时入口 · 线程/内存', '1.1 Driver to runtime entry · thread/memory'),
            'serverToOffer': ('1.2 运行时入口到进入队列 · 内存/锁', '1.2 Runtime entry to enqueue · memory/lock'),
            'mailboxResidence': ('1.3 入队到消费者取走 · 线程等待/合批', '1.3 Enqueue to dequeue · thread wait/batching'),
            'extractedToReserved': ('1.4 取走到索引预留 · 线程/内存', '1.4 Dequeue to reservation · thread/memory')}
        for sample in summary['samples']:
            if sample['kind'] != 'diagnostic' or sample['variant'] == 'JRAFT':
                continue
            for key, label in admission_labels.items():
                value = sample['admission']['spans'][key]
                lines.append(f'| {sample["variant"]} | {sample["repetition"]} | {label[0 if zh else 1]} | {value["meanMs"]:.3f} / {value["p99Ms"]:.3f} |')
        lines += ['', '### '+('12：从提交派发到开始业务计算' if zh else '12: commit dispatch to business computation'), '',
                  ('H 的四段是与第 12 项相交后的顺序分区，均值之和等于该项均值。它们不是完整 I/O 或回调服务时间；正在运行的 State 可以在协议线程收取回执之前看到已发布的持久化进度，所以最后两段可能为零。J 没有相同提交写盘链路，见下方前序业务与其余时间分区。' if zh else 'H has four ordered partitions clipped to position 12; their means sum to its mean. These are not complete I/O/callback service times. Running State work may observe published durable progress before the protocol owner collects completion, so the last partitions may be zero. J lacks this commit-disk chain; its preceding-business/residual partition follows below.'), '',
                  '| Variant | Trial | '+('子步骤 | Mean / P99 ms' if zh else 'Child | Mean / P99 ms')+' |', '|---|---:|---|---:|']
        commit_labels = {
            'commitQueueOverlap': ('12.1 等提交记录开始写 · 存储队列', '12.1 Wait to start commit write · storage queue'),
            'commitIoOverlap': ('12.2 等提交记录持久化 · 磁盘', '12.2 Wait for commit durability · disk'),
            'commitCallbackOverlap': ('12.3 已持久化，等待协议线程确认 · 线程', '12.3 Durable to owner confirmation · thread'),
            'afterCallbackOverlap': ('12.4 已确认，等待 State 开始计算 · 线程', '12.4 Confirmed to State computation · thread')}
        for sample in summary['samples']:
            if sample['kind'] != 'diagnostic' or sample['variant'] == 'JRAFT':
                continue
            for key, label in commit_labels.items():
                value = sample['attribution']['distributions'][key]
                lines.append(f'| {sample["variant"]} | {sample["repetition"]} | {label[0 if zh else 1]} | {value["meanMs"]:.3f} / {value["p99Ms"]:.3f} |')
        lines.append('')
        path_file = cold.parent / 'pipeline-paths.json'
        paths = json.loads(path_file.read_text())
        labels = {
            'phase9.beforeSend': ('9A 接纳到首次发送', '9A Admission to first send'),
            'phase9.replication': ('9B 首次发送到 ACK（即第 8 项）', '9B First send to ACK (position 8)'),
            'phase9.ackToDispatch': ('9C ACK 到提交派发', '9C ACK to commit dispatch'),
            'allFollowers.queue': ('8 对端入口到 I/O（所有对端条目）', '8 Follower entry to I/O (all follower entries)'),
            'allFollowers.persistence': ('8 对端同步存储（所有对端条目）', '8 Follower persistence (all follower entries)'),
            'phase8.outboundAndReceive': ('8.1 发送到对端处理入口', '8.1 Send to follower handler'),
            'phase8.followerQueue': ('8.2 首 ACK 对端排队', '8.2 First-ACK follower queue'),
            'phase8.followerPersistence': ('8.3 首 ACK 对端持久化', '8.3 First-ACK follower persistence'),
            'phase8.followerCompletion': ('8.4 对端落盘到回 ACK', '8.4 Follower durable to ACK'),
            'phase8.returnAndLeaderConsumption': ('8.5 ACK 返回与 Leader 消费', '8.5 ACK return and leader handling'),
            'winnerPersistence.FORCE_DATA': ('8.3.1 首 ACK 对端同步日志数据', '8.3.1 First-ACK follower data force'),
            'winnerPersistence.FORCE_METADATA': ('8.3.2 首 ACK 对端同步元数据', '8.3.2 First-ACK follower metadata force'),
            'winnerPersistence.FORCE_DIRECTORY': ('8.3.3 首 ACK 对端同步目录', '8.3.3 First-ACK follower directory force'),
            'winnerPersistence.other': ('8.3.4 对端持久化其余工作', '8.3.4 Remaining follower persistence work'),
            'phase12.previousBusiness': ('12 等待期间前序业务重叠', '12 Overlap with preceding business'),
            'phase12.other': ('12 其余提交持久化与调度', '12 Remaining persistence and scheduling')}
        lines += ['## '+('持续负载子步骤：第 8、9、12 项' if zh else 'Sustained children: positions 8, 9 and 12'), '',
                  ('所有对端条目是另一组样本，不能加进首 ACK 路径。JRaft 缺少首 ACK 对端的入口关联，因此对应细项 UNKNOWN，不能用所有对端平均替代它。第 12 项的前序业务重叠只是分区，不是独占根因。' if zh else
                   'All-follower entries form a separate cohort and cannot be added to the first-ACK path. JRaft lacks the first-ACK peer entry correlation: detailed cells are UNKNOWN, not replaced with all-follower averages. Previous-business overlap in 12 is a partition, not exclusive causation.'),'',
                  '| Child | H before Mean ms | H current Mean ms | J Mean ms | H − J |',
                  '|---|---:|---:|---:|---:|']
        for key,label in labels.items():
            vals=[complete_path_mean(paths,v,key) for v in VARIANTS]
            lines.append('| '+label[0 if zh else 1]+' | '+' | '.join(fmt(v) if v is not None else 'UNKNOWN' for v in vals)+' | '+gap(vals[1],vals[2])+' |')
        lines.append('')
        for variant in ('H_BEFORE','H_AFTER'):
            coverage=paths[variant].get('coverage',{})
            unknown=len(coverage.get('unknownFirstAckAttemptRequests',[]))
            lines.append((f'{variant}：{unknown} / {coverage.get("totalRequests",6144)} 条请求的首 ACK 发生在同一 RPC 重发之后，缺少逐次尝试身份；对应第 8 项细分全量均值为 UNKNOWN。父区间和全部请求保留；已知子集统计及请求 ID 保留在 JSON，不替代全量值。所有对端表采用每条日志的首次处理和存储区间，额外重发操作不包含在这个独立样本组。' if zh else
                f'{variant}: {unknown} / {coverage.get("totalRequests",6144)} first ACKs followed a retry of the same RPC, without per-attempt identity. Full-cohort position-8 child means are UNKNOWN where coverage is incomplete. Parent spans and every request remain. Known-subset statistics and IDs remain in JSON, never substituted for full means. The separate all-follower cohort uses first observed handling/storage per entry and excludes additional retry operations.'))
        lines.append('')
        deep = json.loads((cold.parent/'pipeline-deep-summary.json').read_text())
        lines += ['### '+('9A：是否真的提前发送，以及落盘后仍在等什么' if zh else '9A: actual early sending and remaining post-durability waits'), '',
                  ('“发送早于持久化标记”按请求计数，H 使用 DURABLE、J 使用 IO 结束标记。标记在持久化发布之后记录，不能把这些数量全部解释为物理落盘前发送；旧 H 也可能出现发布与标记之间的竞争。当前内存前缀复制能力另有源码和原生门禁证明，不能提前提交。下面只分解持久化标记到首次发送的非负剩余区间；提前发送的请求在此记 0，全部请求保留。' if zh else 'Sent-before-durable-marker counts compare H DURABLE and J IO-end observations. Markers follow persistence publication, so these counts do not all establish physical pre-force sends; old H can also race publication against its marker. Accepted-memory replication is separately source/native-gate qualified and cannot bypass commit durability. Below, only the nonnegative remaining marker-to-first-send span is partitioned; early sends contribute zero and all requests remain.'), '',
                  '| Variant | '+('发送早于持久化标记 / 请求数 | 标记后到发送 Mean / P99 ms' if zh else 'Sent before durable marker / requests | Marker-to-send Mean / P99 ms')+' |',
                  '|---|---:|---:|']
        for variant in VARIANTS:
            value=deep[variant];cost=value['postDurable']
            lines.append(f'| {variant} | {value["sentBeforeDurable"]} / {value["count"]} | {cost["meanMs"]:.3f} / {cost["p99Ms"]:.3f} |')
        lines += ['', ('各分区的定义和原始计数见 [细分统计](pipeline-deep-summary.json)。同一时刻可能既窗口满、又有协议线程工作；这里按预先声明的优先级分区，不能把分区标签当成唯一根因。J 没有 H 的协议线程循环，因此并非每一行都有同名对应。' if zh else 'Definitions and counts are in [deep statistics](pipeline-deep-summary.json). Window blocking and owner activity can overlap. This uses declared-priority accounting, not unique causal attribution. J has no H-style owner loop, so not every row has an equivalent.'), '',
                  '| Variant | Observed partition | Mean ms | P99 ms |','|---|---|---:|---:|']
        translations={'J_SEND_PREPARATION':'当前发送调用内的准备', 'J_BEFORE_PREPARATION':'进入发送准备调用之前',
            'CURRENT_PREPARATION':'为当前批次取日志和组包', 'OTHER_PREPARATION':'为其他批次取日志和组包',
            'CURRENT_PUBLICATION':'提交当前批次到传输层', 'OTHER_PUBLICATION':'提交其他批次到传输层',
            'COMMIT_CHECK':'协议线程检查提交条件', 'STORAGE_COMPLETION':'协议线程收取存储完成回执',
            'INBOX_ACK':'协议线程处理 ACK', 'INBOX_APPEND':'协议线程接纳追加', 'INBOX_BATCH':'协议线程处理收件队列',
            'HEARTBEAT':'心跳处理', 'PUMP_OTHER':'复制调度中的其余工作', 'OWNER_OTHER':'协议线程其他工作',
            'OWNER_ENTRY':'进入协议线程', 'OUTSIDE_OWNER_QUEUED':'发送已排队，协议线程尚未执行',
            'OUTSIDE_OWNER_NOT_QUEUED':'协议线程未执行，发送尚未排队', 'EARLIER_FLIGHT':'窗口仍由上一批占用',
            'DEFERRED_ACK':'等待本地持久化约束释放', 'WINDOW_TRANSITION':'窗口转换中',
            'PREVIOUS_OUTBOUND':'前一批占窗口：发送到对端入口',
            'PREVIOUS_FOLLOWER_QUEUE':'前一批占窗口：对端排队',
            'PREVIOUS_FOLLOWER_IO':'前一批占窗口：对端持久化',
            'PREVIOUS_FOLLOWER_IO_OTHER':'前一批占窗口：对端持久化中未单列的工作',
            'PREVIOUS_FOLLOWER_FORCE_DATA':'前一批占窗口：对端同步日志数据',
            'PREVIOUS_FOLLOWER_FORCE_METADATA':'前一批占窗口：对端同步恢复元数据',
            'PREVIOUS_FOLLOWER_FORCE_DIRECTORY':'前一批占窗口：对端同步目录',
            'PREVIOUS_FOLLOWER_COMPLETION':'前一批占窗口：对端已落盘，准备回 ACK',
            'PREVIOUS_ACK_RETURN':'前一批占窗口：ACK 返回及消费',
            'PREVIOUS_ACK_BEFORE_RECEIVE':'前一批占窗口：ACK 尚未到 Leader',
            'PREVIOUS_ACK_ADMISSION_WAIT':'前一批占窗口：ACK 等待入队',
            'PREVIOUS_ACK_ADMISSION_WORK':'前一批占窗口：ACK 入队工作',
            'PREVIOUS_ACK_INBOX_WAIT':'前一批占窗口：ACK 已入队，协议线程未取走',
            'PREVIOUS_ACK_PROCESSING':'前一批占窗口：协议线程处理 ACK',
            'PREVIOUS_RETRY_UNRESOLVED':'前一批重发占用窗口；具体尝试耗时 UNKNOWN'}
        for variant in VARIANTS:
            for label,value in sorted(deep[variant]['parts'].items(),key=lambda x:-x[1]['meanMs']):
                if value['meanMs']:
                    display=translations.get(label,label) if zh else label
                    prefix='PREVIOUS_ACK_INBOX_WAIT_'
                    if zh and label.startswith(prefix):
                        owner=label[len(prefix):]
                        display='前一批 ACK 已入队但未处理；此时'+translations.get(owner, '协议线程未运行' if owner=='OUTSIDE_OWNER' else owner)
                    lines.append(f'| {variant} | {display} (`{label}`) | {value["meanMs"]:.3f} | {value["p99Ms"]:.3f} |')
        lines.append('')
        lines += ['## '+('改动与实验账本' if zh else 'Change and experiment ledger'), '',
                  ('本轮 H_BEFORE→H_AFTER 同时包含内存复制、有界协议推进、存储句柄与元数据日志、State 通知和结果分区。上面的差额只能归因到这个整体组合。各部件独立收益、交互和回退成本均为 UNKNOWN；不能声称五项都提速。' if zh else 'H_BEFORE→H_AFTER combines accepted-memory replication, bounded protocol progress, retained storage handles and metadata journaling, State notification and result stripes. Deltas establish only the combined effect. Individual gains, interactions and rollback costs remain UNKNOWN.'), '',
                  '| '+('方案 | 本轮状态 | 判断范围' if zh else 'Option | Status here | Decision scope')+' |',
                  '|---|---|---|',
                  ('| 组合流水线 | 已测量，见前后对照 | 仅限此窗口、批次和负载；不推断单项贡献 |' if zh else '| Combined pipeline | Measured above | This window, batch and workload; no component attribution |'),
                  ('| 单独唤醒、缩锁、旧版提交调度 | 本轮 NOT_RUN；旧报告保留 | 旧架构结论不能直接代替新实现的验证 |' if zh else '| Isolated wakeup, lock narrowing and old commit scheduling | NOT_RUN here; historical reports retained | Old architecture findings do not qualify the new implementation |'),
                  ('| 更大窗口、更大批次、减少持久性要求 | NOT_RUN | 前两项需独立对齐实验；降低持久性不是本轮候选 |' if zh else '| Larger windows/batches or weaker durability | NOT_RUN | First two need isolated matched runs; weaker durability is outside this task |'), '',
                  '[Historical owner progress](../2026-11-05-owner-progress/final-report.'+language+'.md) · [Historical autonomous storage](../2026-11-07-autonomous-storage/final-report.'+language+'.md) · [Historical first-write detail](../2026-11-08-delivery-detail/README.'+language+'.md)', '',
                  ('验收下一项优化时，需同时降低所针对的独占等待和无 agent 全程耗时，并检查 P99、低负载和跨 Group 公平性；若只把等待移到另一个阶段，不算消除了瓶颈。任期、持久化多数派、提交记录与 Apply 成功条件保持不变。' if zh else 'Accept a follow-up only if it reduces the targeted exclusive wait and agent-free E2E, while checking P99, low-load behavior and cross-Group fairness. Moving a wait to another stage is not removing it. Preserve term, durable quorum, commit-record and Apply success requirements.'), '']
        lines += ['## '+('冷首笔与原子子步骤' if zh else 'Cold first write and exclusive child steps'),'',
                  ('每个引擎、每种探针配置各 3 次新 JVM 首笔。没有上一笔业务；启动仍包括选主与 NO_OP。只有 3 次，P99/TPS 为 N/A。下面的独占子区间只在同一个父区间内部相加；方法 self 包含未打点调用和线程停顿，不是 CPU 指令级原子时间。' if zh else
                   'Three fresh-JVM first writes per engine/profile. No preceding business write; startup still includes election and NO_OP. P99/TPS are N/A. Exclusive children add only within their parent. Method self time includes unobserved callees and pauses, not CPU-instruction atomic time.'),'',
                  ('H 的 1.1～1.4 与上方准入四段一致。5.1=状态安装到 Apply 标记；5.2=Apply 到结果发布；5.3=发布到结果线程消费；5.4=消费到响应决定；5.5=响应决定到开始派发（含收条清理）；5.6=派发到调用方观察完成。它们分割第 5 项，不包含后续步骤。9.1/9.2/9.3 对应 9A/9B/9C；8.1～8.5 见上方表。10.1/11.1/12.3/12.4 共同分割第 12 项。8.F1/F2 是两个对端的并行存储视图，不能再加到第 8 项。J 的 1.1/1.2 是 apply 调用与后续接纳等待，5.1/8.1/12.1 是其完整父区间，不能与 H 同号细项直接对齐。' if zh else 'H 1.1–1.4 follow the four admission spans above. 5.1=installation to Apply marker; 5.2=Apply to result publication; 5.3=publication to result-worker consumption; 5.4=consumption to response decision; 5.5=decision to delivery start, including receipt retirement; 5.6=delivery to caller observation. These partition 5 and exclude later work. 9.1/9.2/9.3 map to 9A/9B/9C; see 8.1–8.5 above. 10.1/11.1/12.3/12.4 partition 12. Parallel follower storage views 8.F1/F2 must not be added to 8. J 1.1/1.2 are its apply call and subsequent admission wait; J 5.1/8.1/12.1 cover their whole parents and are not equivalent to H children with those numbers.'), '',
                  '| Profile | Engine | Trial | E2E ms |','|---|---|---:|---:|']
        for sample in cold_summary['samples']:
            e2e=sample.get('e2eNanos')
            if e2e is None:
                raise ValueError('missing cold E2E')
            lines.append(f'| {sample["profile"]} | {sample["engine"]} | {sample["trial"]} | {e2e/1e6:.3f} |')
        for sample in (s for s in cold_summary['samples'] if s['diagnostic']):
            engine=sample['engine']
            lines += ['',f'### {engine} · '+(f'第 {sample["trial"]} 次诊断首笔' if zh else f'diagnostic first-write trial {sample["trial"]}'),'',
                      '| Child | Wall ms | Exclusive measured methods (ms) |','|---|---:|---|']
            for region in sample['atomic']['regions']:
                items=sorted(region['selfByMethod'].items(),key=lambda x:-x[1])
                costs='; '.join(f'`{name}` {value/1e6:.3f}' for name,value in items if value)
                lines.append(f'| {region["id"]} | {region["durationNanos"]/1e6:.3f} | {costs} |')
            if sample.get('deliveryDetail'):
                lines += ['', ('下面是另一种“显式操作”分区，与上面方法 self 表覆盖相同时间，不能重复相加。5.6 没有 WRITE_RETIRE 操作，操作视图全部 UNOBSERVED 是预期结果；其回调、解码和驱动工作见上面方法视图，并非整段完全没测。' if zh else 'The explicit-operation view below covers the same time as method self above; do not add them together. Position 5.6 has no WRITE_RETIRE operations, so an all-UNOBSERVED operation view is expected. Its callback/decoding/driver method breakdown is above; the span is not wholly unobserved.'), '',
                          '| Focus | Exclusive operation | ms |','|---|---|---:|']
                for region in sample['deliveryDetail']['regions']:
                    for operation,nanos in region['operations']['totals'].items():
                        lines.append(f'| {region["id"]} | `{operation}` | {nanos/1e6:.3f} |')
        lines += ['',('所有三次完整分区、调用树和 JVM 重叠保存在 `single-summary.json`；JVM 重叠只是同时发生的证据，不能与耗时相加，不能自动认定为根因。' if zh else
                     'All three trials, partitions, call trees and JVM overlaps are retained in `single-summary.json`. JVM overlap is temporal evidence, not an additive cost or an automatically established cause.'),'']
        if zh:
            replacements = {'Queue / admission':'排队与接纳', 'Send + durable quorum':'发送与持久化多数派',
                'Commit persistence + State handoff':'提交持久化与 State 交接', 'Compute':'业务计算',
                'Install':'安装状态', 'Result stripe / callback':'结果分区与回调',
                'Network + follower disk + ACK':'网络、对端落盘与 ACK', 'Commit queue':'提交队列',
                'Metadata force':'元数据同步', 'Apply queue':'Apply 队列',
                'Memory replication + durable quorum':'内存复制与持久化多数派', 'FSM queue':'状态机队列',
                'Callback':'结果回调', 'includes':'包含', 'Storage queue':'存储排队',
                'Local log persistence':'本地日志持久化', 'overlaps send':'与发送并行'}
            for index, line in enumerate(lines):
                if any(token in line for token in ('["', '-.')):
                    for original, translated in replacements.items():
                        line = line.replace(original, translated)
                    lines[index] = line
        # Label each container and leaf with its own measured mean, never a sum of P99s.
        import re
        for index, line in enumerate(lines):
            def timed_node(match):
                engine, position, label = match.groups()
                value = stages['H_AFTER' if engine == 'H' else 'JRAFT'][STAGES[int(position)-1][0]]
                timing = 'N/A' if value is None else f'{value["meanMs"]:.3f} ms Mean / {value["p99Ms"]:.3f} ms P99'
                return f'{engine}{position}["{label}<br/>{timing}"]'
            lines[index] = re.sub(r'([HJ])(\d+)\["([^"]+)"\]', timed_node, line)
        document = '\n'.join(lines)
        diagram = document.split('```mermaid\n', 1)[1].split('```', 1)[0]
        (output/f'flow.{language}.mmd').write_text(diagram)
        (output/f'README.{language}.md').write_text(document)



if __name__ == '__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--measurement',type=Path,required=True)
    p.add_argument('--cold-summary',type=Path,required=True)
    p.add_argument('--output',type=Path,required=True)
    a=p.parse_args();report(a.measurement,a.cold_summary,a.output)
