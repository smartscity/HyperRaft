"""Render paired stage distributions as readable Markdown, Mermaid and standalone SVG."""
from html import escape
from pathlib import Path
from normal_stage_analysis import STAGES, distribution
from normal_stage_resources import render_resource_svg


def pooled(cases):
    result = {}
    for engine in ('HYPERRAFT', 'JRAFT'):
        selected = [c for c in cases if c['engine'] == engine]
        samples = [r for c in selected for r in c['requests']]
        stages = {}
        for key, title, additive in STAGES:
            values = [r['stages'][key] for r in samples if key in r['stages']]
            stages[key] = dict(title=title, additive=additive, status='MEASURED' if values else 'NOT_APPLICABLE',
                               **(distribution(values) if values else {}))
        result[engine] = dict(count=len(samples), stages=stages,
                              total=distribution([r['total'] for r in samples]))
    return result


def label(value):
    if value.get('status') == 'NOT_APPLICABLE':
        return 'N/A — no separate commit-index file publication'
    return f"mean {value['meanMs']:.3f} / P50 {value['p50Ms']:.3f} / P99 {value['p99Ms']:.3f} ms"


def render(root, summary, cases):
    root = Path(root)
    pairs = pooled(cases)
    summary['pooled'] = pairs
    lines = ['# Normal account writes: measured stage comparison', '',
             '**COMPLETE — instrumented hosted diagnostic, not a formal capacity baseline.**', '',
             '![Resources along the measured path](resource-flow.svg)', '',
             'Colors identify network, disk, CPU, heap and queue involvement; they are not exclusive resource-time allocations.',
             'Purple P99 labels show observed tails. GC, safepoints and OS scheduling are possible influences across stages,',
             'not proven causes of individual spikes. Replication ACK spans include follower storage and scheduling.',
             'Client RPC is excluded; the network branch is same-host inter-replica transport.', '',
             '![Paired stage durations](stage-comparison.svg)', '',
             'All numbers are measured durations in milliseconds. Green headers cover the **entire request**.',
             'Main-path means add to total mean for the same requests. P50/P99 do not add.',
             'Detailed intervals overlap the main path and each other; do not sum them.', '',
             f"Source: `{summary['source']['commit']}`. Order: HyperRaft / JRaft / JRaft / HyperRaft.",
             'Each case: separate 5 s warmup, fresh 10 s measured fleet, 3 replicas / 1 JVM / 1 Group / 64 inflight.',
             'One request per log entry. Native durability and Leader Apply remain required. Client RPC is excluded.', '',
             '| Engine | Complete request coverage | Whole-request latency |', '|---|---:|---|']
    for engine, pair in pairs.items():
        lines.append(f"| {engine} | {pair['count']}/{pair['count']} | {label(pair['total'])} |")
    lines += ['', '## Additive flow: left HyperRaft, right JRaft', '', '```mermaid', 'flowchart LR']
    for prefix, engine in [('H', 'HYPERRAFT'), ('J', 'JRAFT')]:
        pair = pairs[engine]
        lines += [f'    subgraph {prefix}["{engine} — WHOLE REQUEST: {label(pair["total"])}"]', '        direction TB']
        for i, (key, title, _) in enumerate(STAGES[:5], 1):
            lines.append(f'        {prefix}{i}["{i}. {title}<br/>{label(pair["stages"][key])}"]')
        lines += ['        ' + ' --> '.join(f'{prefix}{i}' for i in range(1, 6)), '    end']
    lines += ['    H ~~~ J', '```', '', '## Per-position comparison', '',
              'Distributions pool the two samples per engine; these are not medians of sample percentiles.', '',
              '| Position | HyperRaft mean / P50 / P99 ms | JRaft mean / P50 / P99 ms | Mean comparison |',
              '|---|---|---|---|']
    for i, (key, title, additive) in enumerate(STAGES, 1):
        h, j = pairs['HYPERRAFT']['stages'][key], pairs['JRAFT']['stages'][key]
        ratio = (f"H/J = {h['meanMs']/j['meanMs']:.2f}x" if 'meanMs' in h and j.get('meanMs', 0) > 0 else 'N/A')
        lines.append(f'| {i}. {title}{" (overlap detail)" if not additive else ""} | {label(h)} | {label(j)} | {ratio} |')
    lines += ['', '## Boundary definitions and interpretation', '',
        '- Submission/admission: driver submit timestamp to HyperRaft index reservation or JRaft LogManager entry.',
        '- Accepted-to-Apply: acceptance to application computation start; includes all native consensus and Apply scheduling.',
        '- Storage queue: acceptance to synchronous log-storage invocation. Includes setup/locks before the invocation.',
        '- Log persistence: full FileLogStorage append (HyperRaft) or RocksDBLogStorage append (JRaft), including internal locks. Batch latency is attributed to every covered request; it is not exclusive per-request CPU time.',
        '- Replication: first native send to first successful covering acknowledgment. Includes follower storage and callback dispatch, not just network flight. HyperRaft uses cumulative match-index ACKs; JRaft uses acknowledged RPC ranges. These are first-response boundaries, not matched-peer RPC histograms.',
        '- Commit dispatch: HyperRaft COMMIT_SUBMITTED after its durable/quorum checks; JRaft FSMCaller.onCommitted entry. This is a native handoff comparison, not identical internal algorithms.',
        '- Commit storage queue and metadata publication: present in HyperRaft. JRaft has no corresponding independent committed-index file publication on this path; N/A does not mean consensus has zero cost.',
        '- Commit-dispatch-to-Apply includes HyperRaft commit I/O plus scheduling/read/decode; JRaft includes FSM queue/read/decode. Commit detail is nested here, not additive.',
        '- Computation and installation use contiguous timestamps in the same shared account implementation. Installation copies cumulative receipts/outbox, so it is state-history dependent.',
        '- Delivery includes result encoding, native progress publication and benchmark completion polling. The adapters retain their different completion plumbing.',
        '- The same driver requests a 0.1 ms park per loop; actual scheduling delay is included in measured latency, not assumed to equal 0.1 ms.', '',
        'Two hosted samples per engine do not establish a production SLA or sole root cause. Instrumentation adds overhead; do not compare these TPS values directly with the uninstrumented four-way run.',
        'Raw JFR, exported events, request-level stages, environment and checksums are retained beside this report.', '',
        '## Individual samples', '', '| Order | Engine | Requests | TPS | Whole-request mean ms |', '|---:|---|---:|---:|---:|']
    for c in cases:
        lines.append(f"| {c['order']} | {c['engine']} | {c['result']['successful']} | {c['result']['requestsPerSecond']:.3f} | {c['stages']['total']['meanMs']:.3f} |")
    (root / 'comparison.md').write_text('\n'.join(lines) + '\n')
    render_svg(root / 'stage-comparison.svg', pairs)
    render_resource_svg(root / 'resource-flow.svg', pairs)


def render_svg(path, pairs):
    width, height = 1500, 1550
    parts = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}">',
             '<rect width="100%" height="100%" fill="#f7f9fc"/>',
             '<style>text{font-family:Arial,sans-serif;fill:#172b4d}.title{font-size:25px;font-weight:bold}.body{font-size:16px}.small{font-size:14px}</style>']
    def text(x, y, value, style='body'):
        parts.append(f'<text x="{x}" y="{y}" class="{style}">{escape(value)}</text>')
    text(30, 40, 'Normal writes — measured latency by position', 'title')
    text(30, 69, 'Same row = same named boundary. Orange = higher mean; blue = lower mean. Bars share one scale.')
    max_mean = max(v['meanMs'] for pair in pairs.values() for v in pair['stages'].values() if 'meanMs' in v)
    for x, engine in [(30, 'HYPERRAFT'), (765, 'JRAFT')]:
        pair = pairs[engine]
        parts.append(f'<rect x="{x}" y="90" width="705" height="95" rx="9" fill="#e1f2e8" stroke="#2f7550"/>')
        text(x + 15, 118, engine + ' — WHOLE REQUEST', 'title')
        text(x + 15, 148, label(pair['total']))
        text(x + 15, 172, f"Coverage: {pair['count']}/{pair['count']} successful requests", 'small')
    for i, (key, title, additive) in enumerate(STAGES):
        y = 213 + i * 101 + (40 if i >= 5 else 0)
        if i == 5:
            text(30, y - 19, 'OVERLAPPING DETAIL — already included above; do not add these durations', 'title')
        h, j = pairs['HYPERRAFT']['stages'][key], pairs['JRAFT']['stages'][key]
        for x, value, other in [(30, h, j), (765, j, h)]:
            parts.append(f'<rect x="{x}" y="{y}" width="705" height="88" rx="7" fill="white" stroke="#cbd5e1"/>')
            text(x + 14, y + 24, f'{i+1}. {title}')
            text(x + 14, y + 48, label(value), 'small')
            if 'meanMs' in value:
                color = '#94a3b8'
                if 'meanMs' in other and value['meanMs'] != other['meanMs']:
                    color = '#d78025' if value['meanMs'] > other['meanMs'] else '#387bb5'
                bar = max(1, 675 * value['meanMs'] / max_mean)
                parts.append(f'<rect x="{x+14}" y="{y+61}" width="{bar:.2f}" height="12" rx="3" fill="{color}"/>')
    text(30, 1514, 'Rows 1–5 partition total mean. Rows 6–12 overlap. Percentiles never add. Instrumented hosted evidence only.', 'small')
    parts.append('</svg>')
    path.write_text('\n'.join(parts))
