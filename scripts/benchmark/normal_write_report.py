"""Render baseline/candidate/JRaft facts without changing raw measurement evidence."""
import argparse
from html import escape
import json
from pathlib import Path

from normal_stage_analysis import STAGES
from normal_stage_locale import STAGE_ZH

VARIANTS = ['BASELINE', 'CANDIDATE', 'JRAFT']
COLORS = ['#64748b', '#0d9488', '#2563eb']
RESOURCE_ZH = ['CPU / 内存 / 准入队列', '共识与 Apply 总区间（父区间）', 'CPU / 内存',
               '内存分配 / 历史复制 / CPU', '回执 / 轮询观察', '存储队列 / 调度',
               '磁盘 / force / 软件与锁', '网络 / Follower 磁盘 / ACK 消费',
               'owner / 磁盘 / 复制门禁', '存储队列 / 调度', '磁盘 / 原子发布 / 锁',
               'Apply 队列 / 读取 / 锁 / 前序业务']
RESOURCE_EN = ['CPU / heap / admission queue', 'Consensus and Apply parent interval', 'CPU / heap',
               'Heap allocation / history copy / CPU', 'Receipt / completion polling', 'Storage queue / scheduling',
               'Disk / force / software and locks', 'Network / follower disk / ACK consumption',
               'Owner / disk / replication gates', 'Storage queue / scheduling', 'Disk / atomic publication / lock',
               'Apply queue / retrieval / locks / prior work']


def triplet(metric):
    return 'N/A' if metric is None else ' / '.join(f'{metric[key]:.3f}' for key in ['meanMs', 'p50Ms', 'p99Ms'])


def render_waterfall(summary, output, lang):
    zh = lang == 'zh-CN'
    base, candidate, jraft = [summary['variants'][v] for v in VARIANTS]
    keys = ['admission', 'commit_ready', 'apply_dispatch', 'compute', 'install', 'delivery']
    deltas = [candidate['stages'][k]['meanMs']-base['stages'][k]['meanMs'] for k in keys]
    labels = ['原始', '1 准入', '9 提交前', '12 Apply 等待', '3 计算', '4 安装', '5 完成', '缓存候选', 'JRaft'] if zh else [
        'Original', '1 Admission', '9 Pre-commit', '12 Apply wait', '3 Compute', '4 Install', '5 Delivery', 'Candidate', 'JRaft']
    totals = [base['total']['meanMs'], candidate['total']['meanMs'], jraft['total']['meanMs']]
    if abs(totals[0]+sum(deltas)-totals[1]) > 1e-8:
        raise ValueError('waterfall partition does not reconcile')
    svg = ['<svg xmlns="http://www.w3.org/2000/svg" width="1600" height="640" viewBox="0 0 1600 640">',
           '<rect width="1600" height="640" fill="#f8fafc"/>',
           '<style>text{font-family:Arial,"PingFang SC",sans-serif;fill:#172033}</style>']
    def text(x, y, value, size=20):
        svg.append(f'<text x="{x}" y="{y}" font-size="{size}">{escape(value)}</text>')
    text(35,45,'Phase B：全程 Mean 变化分解' if zh else 'Phase B: decomposition of the end-to-end mean change',30)
    text(35,82,'同机实测：仅一项缓存优化；各段差额不是独立优化收益。' if zh else
         'Same-runner experiment: one cache change; interval deltas are not independent optimization gains.')
    ceiling = max(totals[0]+sum(max(0,d) for d in deltas), max(totals))*1.15
    def y(value):return 490-value/ceiling*350
    for value in range(0,int(ceiling)+1,10):
        svg.append(f'<path d="M75 {y(value):.3f} H1560" stroke="#e2e8f0"/>')
        text(20,y(value)+6,str(value),18)
    running=totals[0]
    for i,label in enumerate(labels):
        x=90+i*165
        if i in [0,7,8]:
            end=totals[[0,7,8].index(i)];low=0;high=end;color=COLORS[[0,7,8].index(i)];number=f'{end:.3f}'
        else:
            end=running+deltas[i-1];low=min(running,end);high=max(running,end)
            color='#dc2626' if end>running else '#0d9488';number=f'{deltas[i-1]:+.3f}'
            svg.append(f'<path d="M{x-40} {y(running):.3f} H{x+110}" stroke="#64748b" stroke-dasharray="4 4"/>')
            running=end
        svg.append(f'<rect x="{x}" y="{y(high):.3f}" width="110" height="{max(.5,y(low)-y(high)):.3f}" fill="{color}" rx="3"/>')
        text(x,y(high)-12,number,22);text(x-12,525,label,18)
    text(35,580,'单位 ms；1、9、12、3、4、5 组成全程；不叠加第 2 项，不相加分位数。' if zh else
         'Milliseconds; rows 1, 9, 12, 3, 4, 5 partition the request. Do not add row 2 or percentiles.')
    text(35,614,'保留所有长尾；固定在途与增长历史仍需 Phase F 控制实验。' if zh else
         'All tails retained; fixed inflight and growing history still require Phase F controls.')
    svg.append('</svg>');Path(output).write_text('\n'.join(svg)+'\n')


def render_figure(summary, output, lang):
    zh = lang == 'zh-CN'
    names = ['原始 HyperRaft', '缓存候选 HyperRaft', 'JRaft'] if zh else ['Original HyperRaft', 'Cache candidate HyperRaft', 'JRaft']
    title = '普通写入：十二位置实测对照' if zh else 'Normal writes: twelve measured positions'
    rows = [v['stages'][key] for v in summary['variants'].values() for key, _, _ in STAGES]
    scale = max(r['meanMs'] for r in rows if r)
    svg = ['<svg xmlns="http://www.w3.org/2000/svg" width="1800" height="1950" viewBox="0 0 1800 1950">',
           '<rect width="1800" height="1950" fill="#f8fafc"/>',
           '<style>text{font-family:Arial,"PingFang SC",sans-serif;fill:#172033} .muted{fill:#536175} .num{font-variant-numeric:tabular-nums}</style>']
    def text(x, y, value, size=20, color=None, weight=None):
        style = (f'fill:{color};' if color else '') + (f'font-weight:{weight};' if weight else '')
        svg.append(f'<text x="{x}" y="{y}" font-size="{size}" style="{style}">{escape(value)}</text>')
    text(40, 52, title, 34, weight='bold')
    text(40, 88, '同 runner / 相同探针 / 三轮交错 / 64 在途 / 原生持久化 / 不含 Client RPC' if zh else
         'Same runner / common probes / three balanced rounds / 64 inflight / native durability / no client RPC', 21)
    text(40, 122, '条长只比较 Mean，全部行共用比例尺；P50/P99 另列。资源是代码路径角色，不是独占耗时。' if zh else
         'Bar length compares means on one scale; P50/P99 are listed. Resource roles are not exclusive time costs.', 20)
    for n, variant in enumerate(VARIANTS):
        x = 500 + n*420
        total = summary['variants'][variant]['total']
        text(x, 171, names[n], 25, COLORS[n], 'bold')
        text(x, 207, f"Mean {total['meanMs']:.3f} ms", 24)
        text(x, 239, f"P50 {total['p50Ms']:.3f} / P99 {total['p99Ms']:.3f}", 20)
    text(40, 205, '全程耗时' if zh else 'Whole request', 25, weight='bold')
    y = 292
    for index, (key, title_en, _) in enumerate(STAGES):
        if index == 5:
            text(40, y+12, '以下为重叠细节，已计入上方 1–5 项，不能再次相加。' if zh else
                 'Overlapping detail below is already included in rows 1–5; do not add again.', 22, '#9a3412')
            y += 48
        svg.append(f'<rect x="24" y="{y-22}" width="1752" height="119" rx="12" fill="white"/>')
        text(40, y+5, f'{index+1}. '+(STAGE_ZH[title_en] if zh else title_en), 20, weight='bold')
        text(40, y+38, (RESOURCE_ZH if zh else RESOURCE_EN)[index], 17, '#64748b')
        base = summary['variants']['BASELINE']['stages'][key]
        candidate = summary['variants']['CANDIDATE']['stages'][key]
        delta = candidate['meanMs'] - base['meanMs']
        text(40, y+70, ('候选 Mean 变化 ' if zh else 'Candidate mean delta ')+f'{delta:+.3f} ms', 18,
             '#047857' if delta < 0 else '#b91c1c')
        for n, variant in enumerate(VARIANTS):
            x=500+n*420; metric=summary['variants'][variant]['stages'][key]
            if metric is None:
                text(x,y+30,'N/A — 无独立同名文件' if zh else 'N/A — no separate equivalent file',18)
                continue
            width=360*metric['meanMs']/scale
            svg.append(f'<rect x="{x}" y="{y-5}" width="{width:.3f}" height="17" rx="3" fill="{COLORS[n]}"/>')
            text(x,y+42,f"Mean {metric['meanMs']:.3f} ms",23,COLORS[n],'bold')
            text(x,y+75,f"P50 {metric['p50Ms']:.3f} / P99 {metric['p99Ms']:.3f}",19)
        y += 126
    text(40, 1900, 'JVM / OS 抖动可能跨越所有步骤；高 P99 不能单独归因为 GC。分位数不可相加；N/A 不是零。' if zh else
         'JVM / OS jitter can span every step; high P99 alone does not prove GC causation. Never add percentiles; N/A is not zero.', 21, '#6d28d9')
    svg.append('</svg>')
    Path(output).write_text('\n'.join(svg)+'\n')


def render_markdown(summary, output, run_id, lang):
    zh = lang == 'zh-CN'
    labels=['原始 HyperRaft','缓存候选 HyperRaft','JRaft'] if zh else ['Original HyperRaft','Cache candidate HyperRaft','JRaft']
    lines=['# '+('Phase B：同机三轮实测数据' if zh else 'Phase B: three same-runner repetitions'),'',
           f'[GitHub Actions {run_id}](https://github.com/smartscity/HyperRaft/actions/runs/{run_id})', '',
           ('单位 ms；表格为 Mean / P50 / P99。由完整原始请求计算 pooled 分位数，未平均分位数。' if zh else
            'All times in ms; cells show Mean / P50 / P99. Pooled quantiles use complete raw requests, never averaged quantiles.'),'',
           '| '+('位置' if zh else 'Position')+' | '+' | '.join(labels)+' | '+('候选 Mean 变化' if zh else 'Candidate mean delta')+' |',
           '|---|---|---|---|---|']
    for key,title,_ in [('total','Whole request',True),*STAGES]:
        metrics=[summary['variants'][v]['total'] if key=='total' else summary['variants'][v]['stages'][key] for v in VARIANTS]
        delta=metrics[1]['meanMs']-metrics[0]['meanMs']
        title=('全程' if key=='total' else STAGE_ZH[title]) if zh else title
        lines.append('| '+title+' | '+' | '.join(triplet(m) for m in metrics)+f' | {delta:+.3f} |')
    lines += ['', ('1–5 分割全程；2=9+12。其余区间有重叠，不能累加。固定在途、增长历史、托管诊断，不能外推固定到达率或正式容量。' if zh else
        'Rows 1–5 partition the whole request; 2=9+12. Other intervals overlap. Fixed-inflight, growing-history hosted diagnostics do not establish fixed-arrival latency or formal capacity.'), '',
        f'![12 stages](phase-b-stages.{lang}.svg)', '', '## '+('逐样本分布' if zh else 'Per-sample distributions'), '',
        '| Round / position | Runtime | Requests | TPS | Mean / P50 / P99 ms |', '|---|---|---|---|---|']
    for case in summary['cases']:
        lines.append(f"| {case['repetition']} / {case['position']} | {case['variant']} | {case['successful']} | {case['tps']:.3f} | {triplet(case['total'])} |")
    lines += ['', '## '+('样本间离散程度' if zh else 'Between-sample dispersion'), '',
              '| Runtime | Mean min–max / CV | P99 min–max / CV | TPS min–max |', '|---|---|---|---|']
    for v in VARIANTS:
        row=summary['variants'][v]
        def spread(metric):
            cv = metric['coefficientOfVariation']
            return f"{metric['minimum']:.3f}–{metric['maximum']:.3f} / {cv:.2%}"
        lines.append(f'| {v} | {spread(row["sampleDispersion"]["meanMs"])} | '
                     f'{spread(row["sampleDispersion"]["p99Ms"])} | '
                     f'{spread(row["throughputDispersion"])} |')
    lines += ['', '## '+('读取与任务证据' if zh else 'Retrieval and task evidence'), '',
        '| Runtime | Logical reads | Segment calls | Inferred hit rate | Read wall mean ms | Storage monitor ≥1ms total ms | Apply tasks | Mean entries/task |',
        '|---|---|---|---|---|---|---|---|']
    for v in VARIANTS[:2]:
        rs=[c['retrieval'] for c in summary['cases'] if c['variant']==v]
        n=sum(r['logicalReads'] for r in rs);calls=sum(r['segmentReadCalls'] for r in rs);tasks=sum(r['applyTasks'] for r in rs)
        wall=sum(r['logicalReadWall']['meanMs']*r['logicalReads'] for r in rs)/n
        monitor=sum(r['longStorageMonitorWaitMs'] for r in rs)
        lines.append(f'| {v} | {n} | {calls} | {1-calls/n:.2%} | {wall:.6f} | {monitor:.3f} | {tasks} | {n/tasks:.3f} |')
    lines += ['', ('读取墙钟是单次实际操作；monitor 是阈值以上的总量；任务排队不是每请求第 12 项。JRaft 对应内部读探针缺失，不能填零。' if zh else
        'Read wall time measures individual operations; monitor totals are thresholded. Task queue residence is not per-request stage 12. Missing JRaft retrieval probes are not zero.'),'',
        '## '+('请求等待窗口的时间交集' if zh else 'Intersections with request wait windows'),'',
        '| Interval | BASELINE mean ms | CANDIDATE mean ms | JRAFT mean ms |','|---|---|---|---|']
    for key in summary['variants']['BASELINE']['attributionMeanMs']:
        values=[summary['variants'][v]['attributionMeanMs'].get(key) for v in VARIANTS]
        lines.append('| '+key+' | '+' | '.join('N/A' if x is None else f'{x:.6f}' for x in values)+' |')
    lines += ['', ('交集说明等待窗口同时覆盖了什么，不能独立证明因果。已有 Apply 可先于 owner 回调继续，commit 各段按窗口求交。' if zh else
        'Intersections show concurrent work, not independent causal proof. An existing Apply task can precede the owner callback; commit categories are clipped by exact interval intersection.'),'',
        '## '+('来源' if zh else 'Provenance'),'']
    for v,source in summary['sources'].items():lines.append(f'- {v}: `{source["commit"]}`; tree SHA256 `{source["treeSha256"]}`')
    lines.append(f'- Common harness: `{summary["harnessSource"]["commit"]}`')
    Path(output).write_text('\n'.join(lines)+'\n')


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--summary',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--run-id',type=int,required=True)
    args=parser.parse_args();summary=json.loads(args.summary.read_text())
    if summary.get('status')!='COMPLETE' or len(summary.get('cases',[]))!=18:
        raise ValueError('complete eighteen-sample validated comparison required')
    args.output.mkdir(parents=True,exist_ok=True)
    for lang in ['zh-CN','en']:
        render_waterfall(summary,args.output/f'phase-b-waterfall.{lang}.svg',lang)
        render_figure(summary,args.output/f'phase-b-stages.{lang}.svg',lang)
        render_markdown(summary,args.output/f'phase-b-data.{lang}.md',args.run_id,lang)


if __name__=='__main__':main()
