#!/usr/bin/env python3
"""Add a reproducible reading of qualified report sidecars; never run benchmarks.

This publication adapter reads existing populations and only adds display text
and a mean-only diagram. Run after the report generator exits. Without --apply,
it checks the inputs and prints the derived review identity without writing.
"""
import argparse
import hashlib
from html import escape
import json
import math
from pathlib import Path
import xml.etree.ElementTree as ET


VARIANTS = ('H_BEFORE', 'H_AFTER', 'JRAFT')
KINDS = ('fixed-default', 'fixed-history')
INPUTS = ('pipeline-summary.json', 'pooled-stages.json', 'pipeline-paths.json',
          'pooled-fixed.json', 'pooled-delivery.json', 'delivery-wait-detail.json',
          'stage-increments.json', 'acceptance.json', 'report-inputs.json')
BEGIN = '<!-- OWNER_TURN_MEASURED_REVIEW_BEGIN -->'
END = '<!-- OWNER_TURN_MEASURED_REVIEW_END -->'


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read_evidence(root):
    data = {name: json.loads((root / name).read_text()) for name in INPUTS}
    summary, stages, paths = (data[name] for name in INPUTS[:3])
    if summary['status'] != 'COMPLETE' or set(stages) != set(VARIANTS) or set(paths) != set(VARIANTS):
        raise ValueError('complete three-variant evidence required')
    for name, expected in data['report-inputs.json']['files'].items():
        if name in data and digest(root / name) != expected:
            raise ValueError('qualified report input changed: ' + name)
    for variant in VARIANTS:
        samples = [row for row in summary['samples']
                   if row['kind'] == 'diagnostic' and row['variant'] == variant]
        if len(samples) != 3 or {row['repetition'] for row in samples} != {1, 2, 3}:
            raise ValueError('three diagnostic repetitions required')
        for value in (stages[variant]['admission'], paths[variant]['phase9.beforeSend']):
            if value['count'] != 6144 or not math.isfinite(value['meanMs']) or value['meanMs'] < 0:
                raise ValueError('continuous mean view requires complete 6144-request populations')
        for kind in KINDS:
            if data['pooled-fixed.json'][kind][variant]['requests'] != 12288:
                raise ValueError('complete fixed-work population required')
    return data


def number(value):
    return 'UNKNOWN' if value is None else f'{value:.3f}'


def shift_rows(data):
    stages, paths = data['pooled-stages.json'], data['pipeline-paths.json']
    return [dict(variant=variant, count=6144,
                 admissionMeanMs=stages[variant]['admission']['meanMs'],
                 beforeSendMeanMs=paths[variant]['phase9.beforeSend']['meanMs'],
                 requestToFirstSendMeanMs=stages[variant]['admission']['meanMs']
                     + paths[variant]['phase9.beforeSend']['meanMs'])
            for variant in VARIANTS]


def shift_svg(rows, zh):
    """Render adjacent intervals on one shared linear scale; never add P99."""
    def text(cn, en):
        return cn if zh else en
    width, height, left, span = 1400, 490, 300, 840
    ceiling = max(5, math.ceil(max(r['requestToFirstSendMeanMs'] for r in rows) / 5) * 5)
    svg = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}">',
           '<rect width="1400" height="490" fill="#f4f7fb"/>',
           '<g font-family="Arial, PingFang SC, sans-serif" fill="#24364b">']

    def label(x, y, content, size=16, anchor='start', color='#24364b'):
        svg.append(f'<text x="{x}" y="{y}" font-size="{size}" text-anchor="{anchor}" fill="{color}">{escape(content)}</text>')

    label(30, 36, text('接纳提前了，首次发送是否也提前？', 'Earlier admission: did the first send move earlier?'), 25)
    label(30, 65, text('同刻度、连续区间的 Mean：请求开始 → 接纳分界 → 首次发送标记',
                      'Shared-scale contiguous means: request start → admission boundary → first-send marker'))
    for x, color, name in ((30, '#2678c0', text('第 1 项：接纳等待', 'Position 1: admission')),
                           (280, '#bf7a28', text('9A：接纳后等待首次发送', '9A: admitted, awaiting first send'))):
        svg.append(f'<rect x="{x}" y="82" width="15" height="15" rx="2" fill="{color}"/>')
        label(x + 23, 95, name, 15)
    label(1180, 119, text('合计 Mean', 'Total Mean'), 16)
    for tick in range(5):
        value = ceiling * tick / 4
        x = left + span * tick / 4
        label(x, 123, f'{value:g} ms', 13, 'middle', '#52647b')
        svg.append(f'<line x1="{x}" y1="130" x2="{x}" y2="402" stroke="#d9e0e9"/>')
    names = (text('HyperRaft · 改动前', 'HyperRaft · before'),
             text('HyperRaft · 修正后', 'HyperRaft · after'), 'JRaft')
    for index, (row, name) in enumerate(zip(rows, names)):
        y = 146 + index * 90
        svg.append(f'<rect x="20" y="{y-9}" width="1360" height="79" rx="9" fill="#ffffff" opacity="0.86"/>')
        label(35, y + 30, name, 19)
        x = left
        for key, color in (('admissionMeanMs', '#2678c0'), ('beforeSendMeanMs', '#bf7a28')):
            length = row[key] / ceiling * span
            svg.append(f'<rect x="{x:.6f}" y="{y+8}" width="{length:.6f}" height="28" fill="{color}"/>')
            x += length
        label(left, y + 59, f'1: {row["admissionMeanMs"]:.3f} ms    9A: {row["beforeSendMeanMs"]:.3f} ms', 16)
        label(1180, y + 30, f'{row["requestToFirstSendMeanMs"]:.3f} ms', 20)
    label(30, 430, text('各版本内部为同一组 6144 条诊断请求；前后版本是不同实测请求。只合加连续区间的 Mean，不合加 P99。',
        'Within each variant, both intervals cover the same 6144 diagnostic requests. Before/after are separate runs; never add P99.'), 14)
    label(30, 454, text('J 的接纳分界与 H 不同，优先比较合计；首次发送标记不是物理网络发包时刻。',
        'J and H use different admission boundaries: compare the total first. The first-send marker is not the physical wire-send time.'), 14)
    label(30, 478, text('本图不是无阶段探针全程；不能据此计算生产因果占比。',
        'This is not agent-free E2E and cannot establish production causal shares.'), 14)
    svg.append('</g></svg>')
    result = '\n'.join(svg) + '\n'
    ET.fromstring(result)
    return result


def resource_rows(data):
    """Logical CPU equivalents = summed process CPU time / summed resource-window time."""
    result = []
    for kind in KINDS:
        values = {}
        for variant in ('H_AFTER', 'JRAFT'):
            samples = [s for s in data['pipeline-summary.json']['samples']
                       if s['kind'] == kind and s['variant'] == variant]
            if len(samples) != 3:
                raise ValueError('three fixed resource windows required')
            cpu = sum(s['resourcesDelta']['processCpuNanos'] for s in samples)
            elapsed = sum(s['resourcesDelta']['nanoTime'] for s in samples)
            expected = data['pooled-fixed.json'][kind][variant]['rawResourceTotals']['processCpuNanos']
            if cpu != expected or elapsed <= 0:
                raise ValueError('resource-window CPU does not match fixed-work population')
            values[variant] = dict(cpuNanos=cpu, resourceWindowNanos=elapsed, averageLogicalCpus=cpu/elapsed)
        result.append(dict(workload=kind, variants=values))
    return result


def review_lines(data, zh):
    def text(cn, en):
        return cn if zh else en
    stages, paths, fixed = (data[name] for name in ('pooled-stages.json', 'pipeline-paths.json', 'pooled-fixed.json'))
    delivery = data['pooled-delivery.json']['H_AFTER']
    detail = data['delivery-wait-detail.json']['H_AFTER']['parts']
    old, new, _ = shift_rows(data)
    a, j = stages['H_AFTER'], stages['JRAFT']
    admission_change = new['admissionMeanMs'] - old['admissionMeanMs']
    wait_change = new['beforeSendMeanMs'] - old['beforeSendMeanMs']
    total_change = new['requestToFirstSendMeanMs'] - old['requestToFirstSendMeanMs']
    if not (admission_change < 0 and wait_change > 0
            and a['apply_dispatch']['meanMs'] < j['apply_dispatch']['meanMs']
            and a['apply_dispatch']['p99Ms'] < j['apply_dispatch']['p99Ms']):
        raise ValueError('current-run narrative needs review for changed directions')
    language = 'zh-CN' if zh else 'en'
    lines = [BEGIN, '### '+text('先看本次真正改变了什么', 'What actually changed in this run'), '',
        text(f'**接纳提前，首次发送基本没提前。** 第 1 项 Mean 变化 {admission_change:+.3f} ms，9A 多等 {wait_change:.3f} ms；合计 {old["requestToFirstSendMeanMs"]:.3f}→{new["requestToFirstSendMeanMs"]:.3f} ms（{total_change:+.3f} ms）。先看到的是等待位置移动，不能直接称为发送提速。',
             f'**Admission was earlier; the first-send marker was essentially unchanged.** Position-1 Mean changes by {admission_change:+.3f} ms, while 9A waits {wait_change:.3f} ms longer. The total is {old["requestToFirstSendMeanMs"]:.3f}→{new["requestToFirstSendMeanMs"]:.3f} ms ({total_change:+.3f} ms): a movement between waiting locations, not automatically earlier transmission.'), '',
        f'![{text("请求开始到首次发送标记", "Request start to first-send marker")}](waiting-shift.{language}.svg)', '',
        text('各版本内部同一组 6144 条请求：`1=RESERVED−REQUEST.start`，`9A=first SENT−RESERVED`，所以连续区间 Mean 可相加，P99 不可。前后是不同实测请求；J 使用 ACCEPT 分界。此图不是无探针全程或因果占比。',
             'Within each variant, the same 6144 requests have `1=RESERVED−REQUEST.start` and `9A=first SENT−RESERVED`: contiguous means add, P99s do not. Before/after are different measured requests; J uses ACCEPT. This is neither agent-free E2E nor a causal-share calculation.'), '',
        text('| 诊断位置 | H 修正后 Mean/P99 ms | J Mean/P99 ms | 当前判断 |',
             '| Diagnostic position | H after Mean/P99 ms | J Mean/P99 ms | Current reading |'), '|---|---:|---:|---|']
    for key, name, cn, en in [('phase9.beforeSend', '9A', '发前等待优先定位', 'Prioritize before-send waiting'),
                              ('delivery', '5', '结果交付仍有大差额', 'Result delivery remains a large gap'),
                              ('apply_dispatch', '12', '本项 Mean/P99 已低于 J', 'This position has lower Mean/P99 than J')]:
        hval, jval = ((paths['H_AFTER'][key], paths['JRAFT'][key]) if key.startswith('phase9.') else (a[key], j[key]))
        lines.append(f'| {name} | {hval["meanMs"]:.3f} / {hval["p99Ms"]:.3f} | {jval["meanMs"]:.3f} / {jval["p99Ms"]:.3f} | {text(cn,en)} |')
    lines += ['', text(f'第 5 项先看通知→决定 N3 {delivery["notificationToDecision"]["meanMs"]:.3f} ms、清理入队完成→派发 N5 {delivery["retiredToDelivery"]["meanMs"]:.3f} ms。本收条七个清理操作仅 {detail["ownRetirement"]["meanMs"]:.3f} ms，进度可见→通知 N2 {delivery["visibleToNotification"]["meanMs"]:.3f} ms；不能笼统说清理慢。N3 尚有 {detail["decisionWaitRemaining"]["meanMs"]:.3f} ms 未被已观测工作解释，应关联通知发布、结果分区取走及决定开始，不能当作已证实的纯调度时间。',
        f'For position 5, inspect notification-to-decision N3 ({delivery["notificationToDecision"]["meanMs"]:.3f} ms) and retired/enqueued-to-delivery N5 ({delivery["retiredToDelivery"]["meanMs"]:.3f} ms) first. The own receipt’s seven cleanup operations take only {detail["ownRetirement"]["meanMs"]:.3f} ms, and visible-progress-to-notification N2 {delivery["visibleToNotification"]["meanMs"]:.3f} ms. Calling all of this slow cleanup is inaccurate. N3 still has {detail["decisionWaitRemaining"]["meanMs"]:.3f} ms unexplained by observed work: correlate notification publication, result-stripe pickup and decision entry; it is not proven pure scheduling.'), '']
    ack = paths['H_AFTER']['phase8.returnAndLeaderConsumption']
    if ack['count'] != paths['H_AFTER']['coverage']['totalRequests']:
        raise ValueError('complete first-ACK return population required')
    lines += [text(f'8.5 为 {ack["meanMs"]:.3f} ms，包含 ACK 回程、入队和消费，不是纯网络 RTT；按同一首 ACK 身份拆实际收到→入队→取走。第 12 项当前有优势，但未改 State/持久化算法，不能归成它们的独立收益，更不能放松持久化。',
        f'Position 8.5 is {ack["meanMs"]:.3f} ms, combining ACK return, enqueue and handling—not pure RTT. Split reception→enqueue→dequeue for the same first-ACK identity. Position 12 now has an advantage, but State/durability algorithms were unchanged: this is not their isolated gain and does not justify weaker durability.'), '',
        text('| 无探针负载 | H/J CPU ms/请求 | H/J 平均逻辑 CPU 占用 | H 堆分配 KiB/请求，前→后 | H GC 累计收集时间 ms，前→后 |',
             '| Agent-free workload | H/J CPU ms/request | H/J average logical CPU equivalents | H heap KiB/request, before→after | H cumulative GC collection time ms, before→after |'), '|---|---:|---:|---:|---:|']
    for resource in resource_rows(data):
        kind = resource['workload']
        before, after, jraft = (fixed[kind][v] for v in VARIANTS)
        cores = resource['variants']
        lines.append(f'| {kind} | {number(after["cpuMsPerRequest"])}/{number(jraft["cpuMsPerRequest"])} | '
            f'{cores["H_AFTER"]["averageLogicalCpus"]:.3f}/{cores["JRAFT"]["averageLogicalCpus"]:.3f} | '
            f'{number(before["allocatedKiBPerRequest"])}→{number(after["allocatedKiBPerRequest"])} | '
            f'{number(before["gcMillis"])}→{number(after["gcMillis"])} |')
    cpus = data['pipeline-summary.json']['environment']['cpuCores']
    lines += ['', text(f'两引擎接近 runner 的 {cpus} 个逻辑 CPU 供给，H 每请求 CPU 更多：支持额外 CPU 工作/竞争值得优先查，但不证明具体热点或独占根因。平均逻辑 CPU 占用=Σ进程CPU时间/Σ资源窗口时间；不是把墙钟排队算成 CPU。GC 累计收集时间不是 STW 暂停；这些总量不能证明已减少 GC 尾延迟。',
        f'Both engines approach the runner’s {cpus} logical CPUs, while H uses more CPU per request. Extra CPU work/competition merits investigation, but no hotspot or exclusive cause is established. Average logical CPU equivalents = Σprocess CPU time/Σresource-window time, not wall-clock queue time. Cumulative GC collection time is not STW pause time. These aggregates do not establish a GC-tail benefit.'), '']
    trials = []
    for change in data['stage-increments.json']:
        mean, tail = (change['directions'][key] for key in ('meanDeltaMs', 'p99DeltaMs'))
        trials.append(text(f'{change["workload"]}：Mean 改善 {mean["lower"]}/3、P99 改善 {tail["lower"]}/3',
            f'{change["workload"]}: Mean improved {mean["lower"]}/3, P99 improved {tail["lower"]}/3'))
    lines += ['; '.join(trials)+'. '+text('共享主机三轮只支持本轮样本结论；两倍目标仍为 NOT_MET，不把诊断变化换算为无探针收益。',
        'Three shared-runner trials support this sample result only. The 2× target remains NOT_MET; do not translate diagnostic deltas into agent-free gains.'), '',
        text('[阶段](pooled-stages.json) · [路径](pipeline-paths.json) · [通知分区](pooled-delivery.json) · [工作分区](delivery-wait-detail.json) · [全程/资源](pooled-fixed.json) · [逐轮](stage-increments.json) · [验收](acceptance.json)',
             '[Stages](pooled-stages.json) · [Paths](pipeline-paths.json) · [Delivery](pooled-delivery.json) · [Work](delivery-wait-detail.json) · [E2E/resources](pooled-fixed.json) · [Trials](stage-increments.json) · [Acceptance](acceptance.json)'), '', END, '']
    return lines


def add_section(document, section, zh):
    if BEGIN in document or END in document:
        if document.count(BEGIN) != 1 or document.count(END) != 1:
            raise ValueError('ambiguous measured-review block')
        start, end = document.index(BEGIN), document.index(END) + len(END)
        return document[:start] + section.rstrip() + document[end:]
    anchor = '### 收益与采用边界' if zh else '### Benefits and adoption limits'
    if document.count(anchor) != 1:
        raise ValueError('expected adoption boundary once')
    index = document.index(anchor)
    return document[:index] + section + '\n' + document[index:]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--apply', action='store_true', help='write bilingual review and SVGs after report generation')
    args = parser.parse_args()
    root = args.report.resolve()
    data = read_evidence(root)
    if data['acceptance.json']['status'] != 'NOT_MET':
        raise ValueError('current-run review expects the recorded unmet target; re-review prose for other outcomes')
    rows = shift_rows(data)
    artifacts = {}
    for language, zh in (('zh-CN', True), ('en', False)):
        artifacts[f'waiting-shift.{language}.svg'] = shift_svg(rows, zh)
        section = '\n'.join(review_lines(data, zh))
        name = f'README.{language}.md'
        document = add_section((root / name).read_text(), section, zh)
        artifacts[name] = document.replace('\n| before | `', '\n| H_BEFORE | `').replace('\n| r5 | `', '\n| H_AFTER | `')
    receipt = dict(status='PASS', mode='APPLIED' if args.apply else 'CHECK_ONLY',
        workflow=data['pipeline-summary.json']['workflow'], sources=data['pipeline-summary.json']['sources'],
        scriptSha256=digest(Path(__file__)), benchmarkRun=False, statisticsRecomputed=False,
        formula='Within each variant: mean(RESERVED-REQUEST.start) + mean(first SENT-RESERVED) = mean(first SENT-REQUEST.start). J uses its ACCEPT boundary.',
        percentileAddition=False, diagramRows=rows, resourceWindows=resource_rows(data),
        derivedViews=['contiguous interval means', 'process CPU time / resource-window time'],
        sourceDefinitions=['scripts/benchmark/normal_stage_analysis.py:correlate', 'scripts/benchmark/normal_path_breakdown.py:analyze'],
        inputSha256={name:digest(root / name) for name in INPUTS},
        outputSha256={name:hashlib.sha256(value.encode()).hexdigest() for name,value in artifacts.items()})
    if args.apply:
        for name, value in artifacts.items():
            (root / name).write_text(value)
        (root / 'publication/measured-review.json').write_text(json.dumps(receipt, indent=2)+'\n')
    print(json.dumps(dict(status=receipt['status'], mode=receipt['mode'], diagramRows=rows), indent=2))


if __name__ == '__main__':
    main()
