#!/usr/bin/env python3
"""Render validated Phase F data; never combine diagnostic and probe-free timing."""
import argparse
from html import escape
import json
from pathlib import Path

from normal_write_report import render_figure, render_waterfall, render_markdown
from normal_matrix import scenarios

VARIANTS = ['BASELINE', 'CANDIDATE', 'JRAFT']
COLORS = ['#64748b', '#0d9488', '#2563eb']


def number(value, digits=3):
    return 'UNKNOWN' if value is None or isinstance(value, str) else f'{value:.{digits}f}'


def metric(row):
    return ' / '.join(number(row[key]) for key in ['meanMs', 'p50Ms', 'p99Ms'])


def resource_paths(summary, path, language):
    """Draw resource participation, never assign exclusive resource durations."""
    zh = language == 'zh-CN'
    svg = ['<svg xmlns="http://www.w3.org/2000/svg" width="1800" height="1510" viewBox="0 0 1800 1510">',
           '<rect width="1800" height="1510" fill="#f8fafc"/>',
           '<style>text{font-family:Arial,"PingFang SC",sans-serif;fill:#172033}</style>',
           '<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse"><path d="M0 0 L10 5 L0 10Z" fill="#64748b"/></marker></defs>']
    colors={'memory':('#dcfce7','#15803d'), 'disk':('#ffedd5','#b45309'),
            'network':('#dbeafe','#2563eb'),'queue':('#e2e8f0','#475569')}
    def text(x,y,label,size=22,color='#172033'):
        svg.append(f'<text x="{x}" y="{y}" font-size="{size}" style="fill:{color}">{escape(label)}</text>')
    def icon(x,y,kind):
        color=colors[kind][1]
        if kind=='disk':
            shape='<path d="M0 5 V26 C0 34 36 34 36 26 V5"/><ellipse cx="18" cy="5" rx="18" ry="5"/><path d="M0 16 C0 24 36 24 36 16"/>'
        elif kind=='network':
            shape='<path d="M7 7 L31 7 L19 29Z"/><circle cx="7" cy="7" r="5"/><circle cx="31" cy="7" r="5"/><circle cx="19" cy="29" r="5"/>'
        elif kind=='memory':
            shape='<rect x="5" y="5" width="26" height="24" rx="3"/><path d="M0 9 H5 M0 17 H5 M0 25 H5 M31 9 H36 M31 17 H36 M31 25 H36 M10 0 V5 M18 0 V5 M26 0 V5 M10 29 V34 M18 29 V34 M26 29 V34"/>'
        else:
            shape='<rect x="0" y="5" width="8" height="24"/><rect x="13" y="5" width="8" height="24"/><rect x="26" y="5" width="8" height="24"/>'
        svg.append(f'<g transform="translate({x},{y})" fill="none" stroke="{color}" stroke-width="2">{shape}</g>')
    def box(x,y,w,title,detail,kind,second=None):
        bg,border=colors[kind]
        svg.append(f'<rect x="{x}" y="{y}" width="{w}" height="112" rx="13" fill="{bg}" stroke="{border}"/>')
        icon(x+16,y+18,kind)
        text(x+65,y+33,title,23)
        text(x+20,y+69,detail,20)
        if second:text(x+20,y+96,second,18,'#475569')
    def arrow(x1,y1,x2,y2):
        svg.append(f'<path d="M{x1} {y1} L{x2} {y2}" fill="none" stroke="#64748b" stroke-width="2" marker-end="url(#arrow)"/>')
    text(35,48,'耗时发生在哪里：资源路径对照' if zh else 'Where time is spent: resource-path comparison',34)
    text(35,86,'框内是相应测量区间的 Mean；颜色/图标表示资源参与，不是拆分出的独占耗时。' if zh else
         'Numbers are measured interval means. Colors/icons show participation, not exclusive resource costs.',21)
    for i,(kind,label) in enumerate(zip(colors, ['CPU / 内存','磁盘 / force','网络 / 对端持久化','队列 / 共享调度'] if zh else
                                                ['CPU / memory','Disk / force','Network / peer durability','Queues / shared scheduling'])):
        icon(40+i*440,111,kind);text(90+i*440,137,label,21)
    for x,variant,label in [(35,'CANDIDATE','保留缓存版 HyperRaft' if zh else 'Retained-cache HyperRaft'),
                            (925,'JRAFT','SOFA JRaft')]:
        s=summary['variants'][variant]['stages'];total=summary['variants'][variant]['total']['meanMs']
        text(x,197,f'{label} — Mean {total:.3f} ms',29)
        box(x,220,840,'1 入口 / 准入' if zh else '1 Ingress / admission',f'Mean {s["admission"]["meanMs"]:.3f} ms','queue',
            '编码、入队、owner 接纳；不含外部 Client RPC' if zh else 'Encoding, enqueue and owner acceptance; no external client RPC')
        arrow(x+420,332,x+420,357)
        svg.append(f'<rect x="{x}" y="363" width="840" height="301" rx="14" fill="#f1f5f9" stroke="#64748b" stroke-dasharray="6 4"/>')
        text(x+20,397,('9 接纳 → commit 派发' if zh else '9 Accepted → commit dispatch')+f' — Mean {s["commit_ready"]["meanMs"]:.3f} ms',24)
        box(x+15,423,390,'7 本地日志持久化' if zh else '7 Local log durability',f'Mean {s["storage_io"]["meanMs"]:.3f} ms','disk',
            ('WAL + metadata 发布' if zh else 'WAL + metadata publication') if variant=='CANDIDATE' else 'Native RocksDB')
        box(x+435,423,390,'8 首发 → 成功 ACK' if zh else '8 First send → ACK',f'Mean {s["replication"]["meanMs"]:.3f} ms','network',
            '包括 Follower 磁盘与 ACK 消费' if zh else 'Follower disk + ACK consumption')
        text(x+20,572,'本地落盘 ∥ 对端复制：可能重叠，不相加。' if zh else 'Local durability ∥ replication: overlap, do not add.',21)
        text(x+20,608,'第 9 项还含发送前门禁、owner 调度与 quorum 等待。' if zh else 'Row 9 also includes pre-send gates, owner scheduling and quorum waits.',20)
        text(x+20,641,'第 8 项不是纯网络 RTT；框内数字是请求区间 Mean。' if zh else 'Row 8 is not network RTT; numbers are request-interval means.',20)
        arrow(x+420,664,x+420,694)
        svg.append(f'<rect x="{x}" y="700" width="840" height="291" rx="14" fill="#f1f5f9" stroke="#64748b" stroke-dasharray="6 4"/>')
        text(x+20,737,('12 commit 派发 → 业务开始' if zh else '12 Commit dispatch → business start')+f' — {s["apply_dispatch"]["meanMs"]:.3f} ms',23)
        if variant=='CANDIDATE':
            detail=(f'10 排队 {s["commit_queue"]["meanMs"]:.3f} ms / 11 持久化 {s["commit_io"]["meanMs"]:.3f} ms' if zh else
                    f'10 queue {s["commit_queue"]["meanMs"]:.3f} ms / 11 persistence {s["commit_io"]["meanMs"]:.3f} ms')
            box(x+15,760,810,'持久化 commit prefix' if zh else 'Publish durable commit prefix',detail,'disk',
                'temp force → rename → directory force；在第 12 项内部' if zh else 'Temp force → rename → directory force; within row 12')
        else:
            box(x+15,760,810,'原生 commit / FSM 交接' if zh else 'Native commit / FSM handoff','10 / 11: N/A','queue',
                '没有独立同名 commit 文件区间；N/A 不是零' if zh else 'No equivalent separate commit-file interval; N/A is not zero')
        icon(x+20,899,'memory' if variant=='CANDIDATE' else 'queue')
        text(x+73,919,('命中：内存 entry；miss：安全锁 / 文件回退' if zh else 'Hit: memory entry; miss: safe lock / file fallback') if variant=='CANDIDATE' else
            ('原生 FSM 队列 / 日志获取' if zh else 'Native FSM queue / log retrieval'),21)
        text(x+20,962,'本区间还含前序业务、Apply 调度及当前日志解码等待。' if zh else 'Also includes prior business work, Apply scheduling and retrieval/decode.',20)
        arrow(x+420,991,x+420,1009)
        box(x,1016,840,'3 计算 + 4 安装 + 5 完成' if zh else '3 Compute + 4 install + 5 completion',
            f'Mean {s["compute"]["meanMs"]:.3f} + {s["install"]["meanMs"]:.3f} + {s["delivery"]["meanMs"]:.3f} ms','memory',
            '相同业务；安装包含增长的回执 / outbox 历史' if zh else 'Same business; installation includes growing receipt/outbox history')
    svg.append('<rect x="35" y="1160" width="1730" height="180" rx="15" fill="#f3e8ff" stroke="#9333ea"/>')
    svg.append('<path d="M65 1210 H95 L102 1178 L110 1244 L119 1210 H150 L158 1190 L166 1225 L174 1210 H205" fill="none" stroke="#9333ea" stroke-width="3"/>')
    text(235,1215,'JVM / GC / OS 调度尖峰可穿过所有线程和阶段' if zh else 'JVM / GC / OS scheduling spikes can affect every thread and stage',26,'#7e22ce')
    text(65,1260,'尖峰符号是风险示意，不是合成的实测波形；长尾与 GC 时间相交也不等于 GC 导致全部长尾。' if zh else
         'The spike icon is schematic, not a fabricated trace. Temporal overlap with GC does not establish full tail causation.',21)
    text(65,1300,'诊断保留 GC / monitor / force 事件；CPU 与 off-CPU 火焰图 NOT_MEASURED。' if zh else
         'Diagnostics retain GC / monitor / force events; CPU and off-CPU flame graphs are NOT_MEASURED.',21)
    text(35,1395,'可相加路径：1 + 9 + 12 + 3 + 4 + 5；第 2 项 = 9 + 12；不要再加 7 / 8 / 10 / 11。' if zh else
         'Additive path: 1 + 9 + 12 + 3 + 4 + 5. Row 2 = 9 + 12. Do not add 7 / 8 / 10 / 11 again.',23)
    text(35,1440,'图为逻辑依赖；已运行 Apply 可以早于 owner 回调看到 durable commit，不要求新增串行线程跳转。' if zh else
         'Logical dependencies are shown. Active Apply can observe durable commit before the owner callback; no extra thread hop is implied.',21)
    svg.append('</svg>');path.write_text('\n'.join(svg)+'\n')


def matrix_figure(summary, path, language):
    zh = language == 'zh-CN'
    cells = summary['cells']
    scale = max(v['issueLatency']['meanMs'] for cell in cells.values() for v in cell['variants'].values())
    height = 310 + len(cells) * 143
    svg = [f'<svg xmlns="http://www.w3.org/2000/svg" width="1800" height="{height}" viewBox="0 0 1800 {height}">',
           f'<rect width="1800" height="{height}" fill="#f8fafc"/>',
           '<style>text{font-family:Arial,"PingFang SC",sans-serif;fill:#172033;font-variant-numeric:tabular-nums}</style>']
    def text(x, y, value, size=20, color='#172033'):
        svg.append(f'<text x="{x}" y="{y}" font-size="{size}" fill="{color}">{escape(value)}</text>')
    text(35, 48, 'Phase F：固定工作量与固定到达率' if zh else 'Phase F: fixed work and fixed arrivals', 32)
    text(35, 84, '每场景三轮交错；无 Java agent/JFR；条长比较 Mean，所有行共用尺度。' if zh else
         'Three balanced rounds per cell; no Java agent/JFR. Bars compare means on one common scale.', 21)
    text(35, 116, '橙色行存在驱动端丢弃，接纳历史不同：展示观测，不作延迟排名。' if zh else
         'Orange rows have driver drops and unequal accepted histories: observations, not latency rankings.', 21, '#9a3412')
    names = ['原始 HyperRaft', '保留缓存版 HyperRaft', 'JRaft'] if zh else ['Original HyperRaft', 'Retained-cache HyperRaft', 'JRaft']
    for i, label in enumerate(names):
        text(455 + i * 440, 175, label, 25, COLORS[i])
    text(35, 175, '场景 / 同口径条件' if zh else 'Cell / matched conditions', 24)
    for index, (name, cell) in enumerate(cells.items()):
        y = 215 + index * 143
        comparable = cell['latencyRanking'] == 'COMPARABLE_FIXED_WORK'
        svg.append(f'<rect x="20" y="{y-15}" width="1760" height="132" rx="10" fill="{"white" if comparable else "#fff3df"}"/>')
        text(35, y + 14, name, 24)
        s = cell['scenario']
        text(35, y + 46, f'G={s["groups"]} / inflight={s["inflight"]} / {s["payload"]} B', 18)
        text(35, y + 75, f'{s["requests"]}/Group; preload={s["preload"]}', 18)
        text(35, y + 103, ('固定工作量可比' if zh else 'Comparable fixed work') if comparable else 'NOT_COMPARABLE', 18,
             '#047857' if comparable else '#9a3412')
        for i, variant in enumerate(VARIANTS):
            x = 455 + i * 440
            v = cell['variants'][variant]
            m = v['issueLatency']
            svg.append(f'<rect x="{x}" y="{y}" width="{380*m["meanMs"]/scale:.3f}" height="14" rx="3" fill="{COLORS[i]}"/>')
            text(x, y + 43, f'Mean {m["meanMs"]:.3f} ms', 23, COLORS[i])
            text(x, y + 73, f'P50 {m["p50Ms"]:.3f} / P99 {m["p99Ms"]:.3f}', 20)
            text(x, y + 102, f'P99.9 {m["p999Ms"]:.3f} / drops {v["driverDrops"]}', 18)
    text(35, height - 34, '每条成功请求的提交→结果延迟；固定到达率的计划→结果延迟另列于报告。' if zh else
         'Issue-to-result latency for successful requests; scheduled-to-result distributions are listed separately.', 21)
    svg.append('</svg>')
    path.write_text('\n'.join(svg) + '\n')


def resource_rows(summary):
    rows = []
    for name in summary['cells']:
        for variant in VARIANTS:
            samples = [s for s in summary['samples'] if s['scenario']['name'] == name and s['variant'] == variant]
            def per_request(key, divisor):
                values = [s['resourcesDelta'].get(key) for s in samples]
                return sum(values) / sum(s['successful'] for s in samples) / divisor if all(isinstance(v, (int, float)) for v in values) else None
            def total(key):
                values = [s['resourcesDelta'].get(key) for s in samples]
                return sum(values) if all(isinstance(v, (int, float)) for v in values) else None
            rows.append((name, variant, per_request('processCpuNanos', 1e6), per_request('allocatedBytes', 1024),
                         total('gcMillis'), per_request('linuxIo_read_bytes', 1),
                         per_request('linuxIo_write_bytes', 1), max(s['pendingHighWater'] for s in samples)))
    return rows


def render_gates(summary, path, language):
    zh = language == 'zh-CN'
    cases = {v:[c for c in summary['cases'] if c['variant']==v] for v in VARIANTS[:2]}
    lines=['# '+('Phase F：门禁、读取与复制窗口证据' if zh else 'Phase F: gates, retrieval and replication-window evidence'), '',
           ('本页只使用独立诊断，不能与无探针矩阵相减。按请求数加权 Mean；未平均分位数。存储 slot 类型分割各等待窗口，peer 占用和 owner 回调是重叠观察，不再相加。' if zh else
            'Only the separate diagnostic is used here; do not subtract from the probe-free matrix. Means are request-weighted; percentiles are not averaged. Storage slot types partition each wait; peer occupancy and owner-return timing overlap and must not be added.'), '',
           '| Wait intersection / ms | Original | Retained cache |', '|---|---:|---:|']
    keys=list(cases['BASELINE'][0]['replicationGates']['waitIntersections'])
    for key in keys:
        values=[]
        for variant in VARIANTS[:2]:
            rows=[c['replicationGates']['waitIntersections'][key] for c in cases[variant]]
            values.append(sum(r['meanMs']*r['count'] for r in rows)/sum(r['count'] for r in rows))
        lines.append(f'| {key} | {values[0]:.3f} | {values[1]:.3f} |')
    lines+=['','## '+('逐样本 peer 窗口与重传' if zh else 'Per-sample peer windows and retransmissions'), '',
            '| Runtime / round / position | Configured data window | Peer occupancy min–max | Tracked data flights | Protocol retries | Empty probe retries | Left / right censored | Mean entries / flight |',
            '|---|---:|---|---:|---:|---:|---|---:|']
    for c in summary['cases']:
        if c['variant']=='JRAFT':continue
        p=c['replicationGates']['peerWindows'];occupancy=list(p['dataFlightOccupancy'].values())
        lines.append(f'| {c["variant"]} / {c["repetition"]} / {c["position"]} | {p["configuredDataWindow"]} | '
            f'{min(occupancy):.2%}–{max(occupancy):.2%} | {p["trackedDataRequests"]} | {p["retries"]} | {p["emptyProbeRetries"]} | '
            f'{p["leftCensoredRetries"]} / {p["rightCensoredFlights"]} | {p["sendBatchEntries"]["mean"]:.3f} |')
    lines+=['',('这里的重传是 Raft 协议观测，不是压测端重跑。没有自动重试失败的测量样本。JRaft 原生配置允许 pipeline（上限 256），但本轮没有相同内部占用探针，不能将配置值当实际并发。' if zh else
             'These are observed Raft protocol retransmissions, not driver reruns. Failed measurement samples are not automatically retried. JRaft native configuration permits pipelining (limit 256), but equivalent occupancy probes are absent; configuration is not observed concurrency.'), '',
            '## '+('读取与 Apply 队列' if zh else 'Retrieval and Apply queueing'), '',
            '| Runtime | Logical reads | Cache hits / segment calls | Read wall mean ms | Apply task queue mean ms | Entries / task | Storage monitor ≥1ms total ms | Cache monitor ≥1ms total ms | JVM GC pause total ms |',
            '|---|---:|---|---:|---:|---:|---:|---:|---:|']
    for v in VARIANTS[:2]:
        rows=[c['retrieval'] for c in cases[v]];n=sum(r['logicalReads'] for r in rows);tasks=sum(r['applyTasks'] for r in rows)
        read=sum(r['logicalReadWall']['meanMs']*r['logicalReads'] for r in rows)/n
        q=sum(r['applyTaskQueueResidence']['meanMs']*r['applyTaskQueueResidence']['count'] for r in rows)/sum(r['applyTaskQueueResidence']['count'] for r in rows)
        lines.append(f'| {v} | {n} | {sum(r["cacheHitLogicalReads"] for r in rows)} / {sum(r["segmentReadCalls"] for r in rows)} | {read:.6f} | {q:.6f} | {n/tasks:.3f} | '
            f'{sum(r["longStorageMonitorWaitMs"] for r in rows):.3f} | {sum(r["cacheMonitorWaitMs"] for r in rows):.3f} | {sum(r["wholeJvmGcPauseMs"] for r in rows):.3f} |')
    lines+=['',('Apply task queue 是任务排队，不等于第 12 项的请求等待；短队列不能排除前序业务/读取占用。monitor 仅捕获 ≥1ms 的等待；GC 总量不能解释某条请求的全部尾延迟。JRaft 对应读取/锁探针为 N/A。' if zh else
             'Apply task queueing is not request stage 12; a short queue does not exclude prior business/retrieval work. Monitor observations include only waits ≥1ms. Aggregate GC does not explain an individual request tail. Equivalent JRaft retrieval/monitor probes are N/A.'), '']
    path.write_text('\n'.join(lines))


def render_matrix(summary, path, run, language):
    zh = language == 'zh-CN'
    lines = ['# ' + ('Phase F：固定工作量矩阵' if zh else 'Phase F: fixed-work matrix'), '',
             f'[GitHub Actions {run}](https://github.com/smartscity/HyperRaft/actions/runs/{run})', '',
             ('原始 / 保留缓存版 / JRaft，每格三轮；108 个正常写入样本与 12 个独立存储读取样本。' if zh else
              'Original / retained cache / JRaft, three rounds per cell; 108 normal-write samples and 12 separate storage-read samples.'), '',
             ('单位 ms。分位数由原始请求合并计算；不平均分位数。以下是无探针结果，不与诊断耗时相减。' if zh else
              'Milliseconds. Pooled quantiles are recomputed from raw requests, never averaged. Probe-free results are not subtracted from diagnostic timing.'), '',
             ('COMPARABLE_FIXED_WORK 指工作量及接纳历史符合本实验口径，不代表内部持久化实现和观测成本相同。HyperRaft 原生存储指标仍开启；JRaft 使用现有 native metrics=false 配置，缺少对应 force/队列计数；这部分观测开销未单独消融。' if zh else
              'COMPARABLE_FIXED_WORK means work and accepted history meet this experiment contract, not identical persistence implementations or observation costs. HyperRaft native storage metrics remain enabled; JRaft retains native metrics=false with no equivalent force/queue counters. This observation overhead was not independently ablated.'), '',
             f'![Matrix](phase-f-matrix.{language}.svg)', '',
             ('| 场景 | 可比性 | 原始 Mean / P50 / P99 | 缓存版 Mean / P50 / P99 | JRaft Mean / P50 / P99 | 缓存相对原始 Mean |' if zh else
              '| Cell | Comparability | Original Mean / P50 / P99 | Cache Mean / P50 / P99 | JRaft Mean / P50 / P99 | Cache vs original Mean |'),
             '|---|---|---|---|---|---|']
    for name, cell in summary['cells'].items():
        values = [cell['variants'][v]['issueLatency'] for v in VARIANTS]
        comparable = cell['latencyRanking'] == 'COMPARABLE_FIXED_WORK'
        delta = f'{(values[1]["meanMs"]/values[0]["meanMs"]-1)*100:+.2f}%' if comparable else 'NOT_COMPARABLE'
        lines.append('| '+name+' | '+cell['latencyRanking']+' | '+' | '.join(metric(v) for v in values)+' | '+delta+' |')
    lines += ['', '## '+('全部分位数、吞吐与离散程度' if zh else 'All quantiles, throughput and dispersion'), '',
              '| Cell | Runtime | Mean / P50 / P95 / P99 / P99.9 / Max ms | TPS min–max | Sample mean min–max / CV | Drops |',
              '|---|---|---|---|---|---|']
    for name, cell in summary['cells'].items():
        for variant in VARIANTS:
            v = cell['variants'][variant]; m = v['issueLatency']; d = v['meanDispersion']; t = v['throughputDispersion']
            lines.append(f'| {name} | {variant} | '+ ' / '.join(number(m[k]) for k in ['meanMs','p50Ms','p95Ms','p99Ms','p999Ms','maxMs'])
                +f' | {t["minimum"]:.1f}–{t["maximum"]:.1f} | {d["minimum"]:.3f}–{d["maximum"]:.3f} / {d["coefficientOfVariation"]:.2%} | {v["driverDrops"]} |')
    lines += ['', '## '+('固定到达率：从计划时刻起算' if zh else 'Fixed arrivals: latency from intended send time'), '',
              '| Cell | Runtime | Scheduled → result Mean / P50 / P99 ms | Issue → result Mean / P50 / P99 ms | Drops |',
              '|---|---|---|---|---|']
    for name, cell in summary['cells'].items():
        if not cell['scenario']['arrivalRate']:
            continue
        for variant in VARIANTS:
            v = cell['variants'][variant]
            lines.append(f'| {name} | {variant} | {metric(v["scheduleLatency"])} | {metric(v["issueLatency"])} | {v["driverDrops"]} |')
    lines += ['', ('DRIVER_DROP 发生在压测端容量已满、尚未提交业务请求时；不是服务端拒绝。所有意图均保留。不同接纳历史禁止作延迟优劣排名。5,000/s 是短突发，非稳态容量；账户回执/outbox 仍随历史增长。' if zh else
        'DRIVER_DROP means the bounded driver was full before issuing a business request; it is not a server rejection. Every intention is retained. Different accepted histories forbid latency ranking. 5,000/s is a short burst, not steady capacity; receipt/outbox history continues growing.'), '',
        '## '+('资源：整个 JVM 的测量窗口' if zh else 'Resources: whole-JVM measurement brackets'), '',
        '| Cell | Runtime | CPU ms / success | Java allocation KiB / success | GC ms (3 samples) | Linux read bytes / success | Linux write bytes / success | Driver pending max |',
        '|---|---|---:|---:|---:|---:|---:|---:|']
    for row in resource_rows(summary):
        lines.append('| '+' | '.join([row[0],row[1],*[number(value) for value in row[2:]]])+' |')
    lines += ['', ('CPU 包含三副本、原生线程和驱动；分配量只计 Java 堆，不包含 RocksDB 等原生分配。Linux I/O 是进程物理计数，不等于逻辑日志读取次数。0 读取字节可能只是页缓存命中。GC 累计暂停时间不证明某条 P99 请求的因果。原始 before/after 和非原子 Prometheus 抓取均保留。' if zh else
        'CPU includes three replicas, native threads and the driver. Allocation counts Java heap only, excluding native RocksDB allocations. Linux physical I/O is not logical log-read count; zero read bytes can reflect page-cache hits. Aggregate GC time does not prove causation for a P99 request. Raw before/after counters and non-atomic Prometheus scrapes are retained.'), '',
        ('GNU time 的 CPU、最大 RSS 和上下文切换覆盖整个 JVM 生命周期，含预热、启动与验证；保存在逐样本 lifecycle.txt，不能冒充测量窗口值。锁与队列的细分来自独立诊断，未把探针加入主矩阵。' if zh else
        'GNU time CPU, maximum RSS and context switches cover the entire JVM lifecycle, including warmup/startup/verification; per-sample lifecycle.txt files preserve them, not as measured-window values. Lock/queue details come from the separate diagnostic; probes are absent from this matrix.'), '',
        '## '+('独立存储读取：Cache Cold / Warm' if zh else 'Separate storage reads: cache cold / warm'), '',
        '| Round / position | Runtime | Cold Mean / P50 / P99 ms | Warm Mean / P50 / P99 ms | Cold / warm segment calls |',
        '|---|---|---|---|---|']
    for sample in summary['storageOnly']:
        cold, warm = [sample['phases'][p] for p in ['CACHE_COLD','CACHE_WARM']]
        lines.append(f'| {sample["repetition"]} / {sample["position"]} | {sample["variant"]} | {metric(cold["latency"])} | {metric(warm["latency"])} | {cold["segmentCalls"]} / {warm["segmentCalls"]} |')
    lines += ['', ('每次重开同一 128 条 durable 日志，先读 128 次，再读 8,192 次。冷的是派生缓存；没有清 OS 页缓存。阶段间还存在 JVM 预热差异，不能把全部时间差归于缓存。JRaft 对应试验 N/A，不把文件读取速度当共识 TPS。' if zh else
        'Each sample reopens the same 128 durable entries, reads them once and then performs 8,192 repeated reads. Only the derived cache is cold; OS pages are not evicted. JVM warmup also differs between phases, so the entire time gap is not solely a cache effect. JRaft equivalent: N/A; file-read speed is not consensus TPS.'), '',
        '## '+('逐样本' if zh else 'Per sample'), '',
        '| Cell / round / position | Runtime | Success / drops | Mean / P50 / P99 ms | TPS |', '|---|---|---|---|---|']
    for s in summary['samples']:
        lines.append(f'| {s["scenario"]["name"]} / {s["repetition"]} / {s["position"]} | {s["variant"]} | {s["successful"]} / {s["driverDrops"]} | {metric(s["issueLatency"])} | {s["tps"]:.2f} |')
    lines += ['', ('每格仅三次同主机实验，4,096 次完成的 P99.9 仅约四条尾部观测；范围/CV 是描述性离散，不是跨机器独立置信区间。不同硬件的 A/B/C 报告不能拼接成优化曲线。' if zh else
        'Only three same-host samples per cell; with 4,096 completions P99.9 represents roughly four tail observations. Ranges/CV describe dispersion, not independent cross-machine confidence intervals. A/B/C reports on different hardware cannot be spliced into an optimization curve.'), '']
    path.write_text('\n'.join(lines))


def render(diagnostic, matrix, output, run):
    if diagnostic['status'] != 'COMPLETE' or matrix['status'] != 'COMPLETE':
        raise ValueError('complete validated inputs required')
    if diagnostic['sources'] != matrix['sources']:
        raise ValueError('diagnostic/matrix source mismatch')
    order = [scenario['name'] for scenario in scenarios()]
    if set(matrix['cells']) != set(order):
        raise ValueError('complete matrix cell set required')
    matrix = dict(matrix, cells={name: matrix['cells'][name] for name in order})
    output.mkdir(parents=True, exist_ok=True)
    for language in ['zh-CN', 'en']:
        resource_paths(diagnostic, output / f'phase-f-resource-paths.{language}.svg', language)
        render_gates(diagnostic, output / f'phase-f-gates.{language}.md', language)
        for kind, function in [('stages',render_figure),('waterfall',render_waterfall)]:
            path = output / f'phase-f-{kind}.{language}.svg'
            function(diagnostic, path, language)
            text = path.read_text().replace('Phase B','Phase F').replace('缓存候选','保留缓存版').replace('Cache candidate','Retained cache')
            text = text.replace('保留所有长尾；固定在途与增长历史仍需 Phase F 控制实验。','全部长尾保留；固定工作量矩阵另列，不能与诊断耗时相减。')
            text = text.replace('All tails retained; fixed inflight and growing history still require Phase F controls.','All tails retained; fixed-work matrix is reported separately, not subtracted from diagnostics.')
            path.write_text(text)
        path = output / f'phase-f-stage-data.{language}.md'
        render_markdown(diagnostic, path, run, language)
        path.write_text(path.read_text().replace('Phase B','Phase F').replace('缓存候选','保留缓存版')
                        .replace('Cache candidate','Retained cache').replace('phase-b-stages.','phase-f-stages.'))
        matrix_figure(matrix, output / f'phase-f-matrix.{language}.svg', language)
        render_matrix(matrix, output / f'phase-f-matrix.{language}.md', run, language)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--diagnostic', type=Path, required=True)
    parser.add_argument('--matrix', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--run', required=True)
    args = parser.parse_args()
    render(json.loads(args.diagnostic.read_text()), json.loads(args.matrix.read_text()), args.output, args.run)
