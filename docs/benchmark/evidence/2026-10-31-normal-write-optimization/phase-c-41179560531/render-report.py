# Frozen renderer for the validated diagnostic run 41179560531.
import json,pathlib,statistics,html,sys
REPO = pathlib.Path(__file__).resolve().parents[5]
sys.path.insert(0,str(REPO/'scripts/benchmark'))
from normal_stage_analysis import STAGES
from normal_write_report import render_figure
from normal_stage_locale import STAGE_ZH
s=json.loads(pathlib.Path(__file__).with_name('comparison.json').read_text())
out=REPO/'docs/benchmark/analysis/2026-10-31-normal-write-optimization'
evidence='../../evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/'
rows={}
for variant in ['BASELINE','CANDIDATE']:
 cs=[c for c in s['cases'] if c['variant']==variant];n=sum(c['successful'] for c in cs)
 waits={k:sum(c['replicationGates']['waitIntersections'][k]['meanMs']*c['successful'] for c in cs)/n for k in cs[0]['replicationGates']['waitIntersections']}
 reasons={k:sum(c['replicationGates']['prepareEntryOpportunities'].get(k,0) for c in cs) for k in ['OFFERED','PROGRESS','PROGRESS_AND_INFLIGHT']}
 assert sum(reasons.values())==2*n
 assert abs(sum(waits['preSend'+k] for k in ['StorageAPPEND','StorageCOMMIT','StorageREAD','StorageUNKNOWN','OutsideStorageSlots'])-waits['preSendTotal'])<1e-6
 rows[variant]=dict(wait=waits,reasons=reasons,n=n,cases=cs)
for lang in ['zh-CN','en']:
 zh=lang=='zh-CN'
 title='Phase C：首发等待门禁诊断' if zh else 'Phase C: diagnosis of pre-send gates'
 lines=['# '+title,'',
 'Actions [41179560531](https://github.com/smartscity/HyperRaft/actions/runs/41179560531) · 18 cases · 3 × B/C/J/J/C/B · EPYC 9V45 · 2 vCPU · Java 21 · native durability.', '',
 ('本轮没有新增运行时优化。原始 d301fd7 与保留缓存的 9942c13 使用同一 9942c13 探针/harness；9942c13 的生产运行时与 Phase B 的 5e10100 相同。不能把本轮 60.432 ms 与上轮 64.160 ms 的差额记成复制优化收益。' if zh else
  'No new runtime optimization is measured here. Original d301fd7 and cache-retained 9942c13 use the same 9942c13 probes/harness; its production runtime equals Phase B 5e10100. The cross-run difference between 60.432 ms and 64.160 ms is not a replication optimization gain.'),'',
 ('完整 ZIP SHA256、原始 manifest、源码/二进制身份、18 个完整请求时间线、无 native dump 干扰、历史/副本校验、本轮新增 peer/存储槽覆盖均在本地重新验证通过。远端正确性：baseline 2、candidate 3、Storage 59；Python 68，均通过。正式容量 NOT_COMPARABLE。' if zh else
  'Full ZIP SHA256, raw manifests, source/binary identity, all eighteen complete timelines, absence of native-dump interference, history/replica checks and new peer/storage-slot coverage passed local revalidation. Remote correctness: baseline 2, candidate 3, Storage 59; Python 68, all passed. Formal capacity: NOT_COMPARABLE.'),'',
 f'[Raw evidence and reproduction]({evidence}README.md) · [Complete comparison]({evidence}comparison.json)','',
 '## '+('全程与十二位置' if zh else 'End-to-end and twelve positions'),'',
 '| Variant | N | Mean ms | P50 ms | P99 ms | P99.9 ms | Max ms |','|---|---:|---:|---:|---:|---:|---:|']
 for v in ['BASELINE','CANDIDATE','JRAFT']:
  d=s['variants'][v]['total'];lines.append(f"| {v} | {d['count']} | {d['meanMs']:.3f} | {d['p50Ms']:.3f} | {d['p99Ms']:.3f} | {d['p999Ms']:.3f} | {d['maxMs']:.3f} |")
 lines+=['',('每格 Mean / P50 / P99，ms。1–5 划分全程；2 = 9 + 12；6–12 有嵌套/重叠，分位数不能相加。' if zh else 'Each cell: Mean / P50 / P99, ms. Stages 1–5 partition the full path; 2 = 9 + 12. Stages 6–12 overlap or nest; never add percentiles.'),'',
 ('| 位置 | 原始 HyperRaft | 缓存 HyperRaft | JRaft |' if zh else '| Position | Original HyperRaft | Cache HyperRaft | JRaft |'),'|---|---:|---:|---:|']
 for i,(key,en,_) in enumerate(STAGES,1):
  vals=[]
  for v in ['BASELINE','CANDIDATE','JRAFT']:
   d=s['variants'][v]['stages'][key];vals.append('N/A' if d is None else ' / '.join(f'{d[k]:.3f}' for k in ['meanMs','p50Ms','p99Ms']))
  lines.append(f'| {i}. {STAGE_ZH[en] if zh else en} | '+' | '.join(vals)+' |')
 render_figure(s,out/f'phase-c-diagnostic-stages.{lang}.svg',lang)
 lines+=['',f'![12 stages](phase-c-diagnostic-stages.{lang}.svg)','',
 '## '+('首发前等待：与哪种存储槽重叠' if zh else 'Pre-send waiting: overlapping storage-slot categories'),'',
 ('这是 RESERVED → 首次 SENT 的请求窗口，不是操作自身耗时。一个请求可能等待其他多个 append 批次。槽覆盖提交到 worker、实际工作和 owner 取回完成的时间，不能标成纯磁盘耗时。' if zh else
  'The request window is RESERVED → first SENT, not an individual operation duration. A request can wait through several other append batches. Slots include worker submission, execution and owner completion consumption; they are not pure device time.'),'',
 f'![Pre-send gates](phase-c-gates.{lang}.svg)','',
 ('| 平均耗时 ms | 原始 | 缓存 |' if zh else '| Mean ms | Original | Cache |'),'|---|---:|---:|']
 for key in ['preSendTotal','preSendStorageAPPEND','preSendStorageCOMMIT','preSendStorageREAD','preSendStorageUNKNOWN','preSendOutsideStorageSlots','preSendPostIoOwnerReturnOverlap']:
  lines.append('| '+key+' | '+' | '.join(f"{rows[v]['wait'][key]:.3f}" for v in rows)+' |')
 lines+=['',('最后一行是存储槽内部的交集，不能再加到前面。READ 包括缓存命中的复制读取，也可能包含冷 I/O；outside 仍需细分，不能全部归因给 JVM。所有样本存储槽边界完整、未知槽数为 0。' if zh else
 'The final row is nested inside the storage slots and is not additive. READ includes cache-hit replication reads and possible cold I/O. Outside time remains unresolved, not automatically JVM overhead. Every sample has complete slot boundaries and zero unknown slots.'),'',
 '## '+('peer 是否真的忙满' if zh else 'Are peer windows saturated?'),'',
 ('| 按日志条数计的 peer 机会 | 原始 | 缓存 |' if zh else '| Entry-weighted opportunity | Original | Cache |'),'|---|---:|---:|']
 for k in ['OFFERED','PROGRESS','PROGRESS_AND_INFLIGHT']:
  lines.append('| '+k+' | '+' | '.join(f"{rows[v]['reasons'][k]} ({rows[v]['reasons'][k]/(2*rows[v]['n']):.3%})" for v in rows)+' |')
 lines+=['',('OFFERED = 新批可直接发送；PROGRESS = nextIndex 落后但没有保留的数据请求；PROGRESS_AND_INFLIGHT = 进度落后且仍有数据在途。每请求两个 peer 机会，不能当成两倍请求或独立耗时。' if zh else
 'OFFERED means the new batch can be sent directly. PROGRESS means nextIndex lags with no retained data request. PROGRESS_AND_INFLIGHT means both progress lag and a retained data flight. There are two peer opportunities per request, not twice as many requests or independent durations.'),'',
 ('| 样本 | 全程 Mean ms | peer 占用范围 | 发送平均条数 | Track → owner ACK Mean ms | 数据重试 |' if zh else '| Sample | E2E mean ms | Peer occupancy range | Send batch entries mean | Track → owner ACK mean ms | Data retries |'),'|---|---:|---:|---:|---:|---:|']
 for v,row in rows.items():
  for c in row['cases']:
   p=c['replicationGates']['peerWindows'];occ=list(p['dataFlightOccupancy'].values())
   lines.append(f"| {c['repetition']}-{c['position']}-{v} | {c['total']['meanMs']:.3f} | {min(occ):.1%}–{max(occ):.1%} | {p['sendBatchEntries']['mean']:.3f} | {p['trackedToOwnerAck']['meanMs']:.3f} | {p['retries']} |")
 lines+=['',('ACK 区间包含传输、Follower 持久化和 Leader 消费响应，不是网络 RTT。没有 JRaft 对应窗口探针，因此不填零或伪造对称结果。slot 与 peer occupancy 互相重叠。' if zh else
 'The ACK interval includes transport, follower persistence and Leader response consumption, not network RTT. Equivalent JRaft window probes are unavailable; no zero or fabricated symmetric result is supplied. Slot and peer occupancy overlap.'),'',
 '## '+('源码机制与下一项试验' if zh else 'Source mechanism and next experiment'),'',
 ('`ReplicaAgent.step` 先 drain inbox；若 append 开始持久化就立即返回，最后的 `scheduleReplication` 没有执行机会。`LeaderReplicationFlow.pump` 的 ready peer 即使没有在途请求，也需要先获得存储槽来读追赶批次。缓存减少了实际读成本，却没有消除这个调度顺序。' if zh else
 '`ReplicaAgent.step` drains the inbox first and returns immediately when append starts persistence, skipping its final `scheduleReplication`. A ready peer in `LeaderReplicationFlow.pump` still needs a storage slot to read its catch-up batch. Cache reuse reduces actual read work but leaves this ordering intact.'),'',
 '```mermaid','flowchart LR',
 ('  subgraph BEFORE[当前路径]' if zh else '  subgraph BEFORE[Current path]'),'    direction TB',
 ('    A["inbox 持续有新 append"] --> B["占用唯一存储槽"]' if zh else '    A["Continuous append ingress"] --> B["Occupy the single storage slot"]'),
 ('    B --> C["step 返回；复制读取仍排队"]' if zh else '    B --> C["Step returns; replication read still queued"]'),
 '    C --> A','  end',
 ('  subgraph TRIAL[待实测试验]' if zh else '  subgraph TRIAL[Candidate to measure]'),'    direction TB',
 ('    D["实际 inbox 进展"] --> E["下一就绪轮优先复制一次"]' if zh else '    D["Actual inbox progress"] --> E["Prefer one ready replication turn"]'),
 ('    E --> F["有复制进展后归还 inbox 优先权"]' if zh else '    E --> F["Return preference to inbox after replication progress"]'),
 '    F --> D','  end','  BEFORE ~~~ TRIAL','```','',
 ('决策：先试有界轮流调度，暂不加入多批在途。收益未知。它可能缩短首发等待，也可能让复制批次变小、force 增多、准入/P99 恶化；必须和缓存基线在同一 runner 对照。不能把上图当成已经测得的优化后性能。' if zh else
 'Decision: first test bounded alternating scheduling; defer multiple flights. Benefit is unknown. It may shorten pre-send waiting while reducing batch size, increasing forces or worsening admission/P99. Compare against the cache baseline on the same runner. The diagram is not a measured after-state.'),'',
 ('保留单批在途、重试身份、current-term quorum、本地 durable 水位和 Follower durable ACK。受控存储测试必须同时覆盖 catch-up 不被 append 饿死、append 继续进展，以及无新 ACK 不提前 commit。完整回归和重复计时后才能决定保留。' if zh else
 'Preserve single-flight identity/retry, current-term quorum, local durability and follower durable ACK. Controlled-storage tests must cover catch-up progress under append backlog, continued append progress and no new commit without ACK. Full regression and repeated timing decide retention.'),'',
 ('当前 CPU/off-CPU 火焰图、精确设备服务时间、操作系统调度延迟仍为 UNKNOWN；图中磁盘/内存标记表示参与机制，不能替代这些缺失测量。' if zh else
 'CPU/off-CPU flame graphs, exact device service time and OS scheduling latency remain UNKNOWN. Disk/memory labels indicate participating mechanisms, not replacements for missing measurements.')]
 storage=json.loads(pathlib.Path(__file__).with_name('storage-windows.json').read_text())
 lines += ['', '## '+('为后续 WAL/Commit 评审保留的操作证据' if zh else 'Operation evidence for the subsequent WAL/commit review'), '',
  ('以下是按操作计的均值，与上面的按请求加权第 7/11 项不同。force 是软件调用墙钟；剩余部分包含写入、文件操作、锁、CPU 和调度，不能全部归为 open/close。' if zh else
   'These means are per operation, unlike the request-weighted stages 7/11 above. Force is software call wall time. Residual includes writes, file operations, locks, CPU and scheduling; it is not exclusively open/close.'), '',
  ('| 运行时 | Append 批次 | 平均条数/append | Commit 次数 | 已完成条数/commit |' if zh else '| Runtime | Append batches | Entries/append | Commit operations | Completed entries/commit |'),
  '|---|---:|---:|---:|---:|']
 for v in rows:
  cs=[c for c in storage['cases'] if c['variant']==v];n=sum(c['completed'] for c in cs);b=sum(c['appendBatches'] for c in cs);commits=sum(c['operations']['COMMIT_IO_BEGIN']['count'] for c in cs)
  lines.append(f'| {v} | {b} | {n/b:.3f} | {commits} | {n/commits:.3f} |')
 lines+=['',('| 运行时 / 操作 | 墙钟均值 ms | 其中 force ms | 剩余 ms | Data / metadata / directory force 次数 |' if zh else '| Runtime / operation | Wall mean ms | Contained force ms | Residual ms | Data / metadata / directory force count |'),'|---|---:|---:|---:|---:|']
 for v in rows:
  cs=[c for c in storage['cases'] if c['variant']==v]
  for op in ['IO_BEGIN','COMMIT_IO_BEGIN']:
   values=[c['operations'][op] for c in cs];n=sum(x['count'] for x in values)
   means=[sum(x[m]['meanMs']*x['count'] for x in values)/n for m in ['wall','force','remaining']]
   forces=[sum(x['forceCounts'].get(k,0) for x in values) for k in ['FORCE_DATA','FORCE_METADATA','FORCE_DIRECTORY']]
   lines.append('| '+v+' / '+op+' | '+' | '.join(f'{x:.3f}' for x in means)+' | '+' / '.join(map(str,forces))+' |')
 lines+=['',('每个 append 操作的三类 force、每个 commit 的 metadata/directory force 均保留。此表不能作为删除 force 的理由，也不能直接除以请求数推导端到端净收益。JRaft 原生 RocksDB force 的等价完整计数缺失，保持 N/A。' if zh else
 'All three force types per append and metadata/directory force per commit remain intact. These observations do not authorize removing forces or deriving an end-to-end gain by amortization. Equivalent complete native RocksDB force counts are unavailable: N/A.')]
 (out/f'phase-c-diagnostic.{lang}.md').write_text('\n'.join(lines)+'\n')
 # A static, exportable two-column plot with one common time scale.
 parts=['<svg xmlns="http://www.w3.org/2000/svg" width="1320" height="700" viewBox="0 0 1320 700">','<rect width="1320" height="700" fill="#f6f8fc"/>']
 def text(x,y,value,size=19,color='#1e293b'):
  parts.append(f'<text x="{x}" y="{y}" font-family="Arial, PingFang SC, sans-serif" font-size="{size}" fill="{color}">{html.escape(value)}</text>')
 text(35,45,'首发前等待的存储槽交集' if zh else 'Storage-slot intersections before first send',30)
 text(35,79,'同一时间比例；表示等待期间槽的用途，不是纯磁盘服务时间。' if zh else 'Common time scale; slot use during a wait, not pure device service time.',20)
 colors=['#d97706','#b45309','#2563eb','#64748b']
 labels=['Append 槽 · WAL / 元数据 / 排队','Commit 槽 · 元数据 / 排队','Read 槽 · 内存或冷读 / 排队','槽外 · owner / 其他待分解'] if zh else ['Append slot · WAL / metadata / queue','Commit slot · metadata / queue','Read slot · memory or cold I/O / queue','Outside slots · owner / unresolved']
 keys=['StorageAPPEND','StorageCOMMIT','StorageREAD','OutsideStorageSlots']
 for col,v in enumerate(rows):
  x=35+col*650;r=rows[v];w=r['wait'];text(x,130,('原始 HyperRaft' if v=='BASELINE' else '缓存 HyperRaft') if zh else ('Original HyperRaft' if v=='BASELINE' else 'Cache HyperRaft'),25)
  text(x,165,f"RESERVED → SENT mean {w['preSendTotal']:.3f} ms",23)
  cursor=x
  for key,color in zip(keys,colors):
   width=w['preSend'+key]/22*580;parts.append(f'<rect x="{cursor:.3f}" y="190" width="{width:.3f}" height="70" fill="{color}"/>');cursor+=width
  for i,(key,label,color) in enumerate(zip(keys,labels,colors)):
   y=315+i*55;parts.append(f'<rect x="{x}" y="{y-16}" width="14" height="14" fill="{color}"/>');text(x+24,y,label,18);text(x+495,y,f"{w['preSend'+key]:.3f} ms",18)
  text(x,565,('peer 数据在途占用率 ' if zh else 'Peer data-flight occupancy ')+f"{min(q for c in r['cases'] for q in c['replicationGates']['peerWindows']['dataFlightOccupancy'].values()):.1%}–{max(q for c in r['cases'] for q in c['replicationGates']['peerWindows']['dataFlightOccupancy'].values()):.1%}",20)
  text(x,602,('进度落后但无数据在途 ' if zh else 'Lagging progress, no data flight ')+f"{r['reasons']['PROGRESS']/(2*r['n']):.2%}",20)
 text(35,658,'槽交集与 peer 占用互相重叠，不能相加。JRaft 对应内部探针缺失：N/A。' if zh else 'Slot intersections overlap peer occupancy: do not add them. Equivalent JRaft probes: N/A.',18)
 parts.append('</svg>');(out/f'phase-c-gates.{lang}.svg').write_text('\n'.join(parts)+'\n')
