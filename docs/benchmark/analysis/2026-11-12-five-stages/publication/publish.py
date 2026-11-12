#!/usr/bin/env python3
"""Publish the dated review from qualified aggregates; never executes a workload."""
import argparse
import html
import json
import re
from pathlib import Path


def read(root, name):
    return json.loads((root / name).read_text())


def pct(after, before):
    return (after / before - 1) * 100


def delivery_diagram(root, stages, zh):
    language = 'zh-CN' if zh else 'en'
    h, j = (stages[v]['delivery'] for v in ('H_AFTER', 'JRAFT'))
    title = '第5项完整诊断区间' if zh else 'Complete diagnostic position 5'
    lines = ['flowchart LR',
             f'  subgraph H["HyperRaft · {title} · {h["meanMs"]:.3f} / {h["p99Ms"]:.3f} ms Mean/P99"]',
             '    direction TB']
    hlabels = (['业务状态已安装', '🧮 等本批后续 Apply 结束<br/>子耗时 UNKNOWN',
                '🧵 发布 ready 通知给结果线程',
                '🧠 本轮收取、检查、清理收条<br/>子耗时 UNKNOWN',
                '🧵 退出收取锁，再派发本轮结果', '驱动记录收到结果'] if zh else
               ['Business state installed', '🧮 Finish later Apply items in this batch<br/>Child cost UNKNOWN',
                '🧵 Publish ready notification to result worker',
                '🧠 Collect, check and retire this turn of receipts<br/>Child cost UNKNOWN',
                '🧵 Leave collection lock, then dispatch results', 'Driver records the result'])
    for index, label in enumerate(hlabels):
        lines.append(f'    H{index}["{label}"]')
    lines += ['    H0 --> H1 --> H2 --> H3 --> H4 --> H5', '  end',
              f'  subgraph J["JRaft · {title} · {j["meanMs"]:.3f} / {j["p99Ms"]:.3f} ms Mean/P99"]',
              '    direction TB']
    jlabels = (['业务状态已安装', '🧮 编码并完成当前条目的 Future', '驱动记录收到结果',
                '随后继续下一条 Apply<br/>前序工作更多体现在后续请求的12'] if zh else
               ['Business state installed', '🧮 Encode and complete this item’s future',
                'Driver records the result', 'Then continue the next Apply item<br/>More prior work appears in that request’s 12'])
    for index, label in enumerate(jlabels[:3]):
        lines.append(f'    J{index}["{label}"]')
    outside = '第5项区间外：' if zh else 'Outside position 5: '
    lines += ['    J0 --> J1 --> J2', '  end',
              f'  Jnext["{outside}{jlabels[3]}"]', '  J2 -.-> Jnext', '  H ~~~ J',
              '  classDef barrier fill:#fde7e7,stroke:#b53d3d,color:#382121',
              '  class H1,H3 barrier']
    (root / f'delivery.{language}.mmd').write_text('\n'.join(lines) + '\n')


def chart(root, stages, zh):
    language = 'zh-CN' if zh else 'en'
    labels = ['1 接纳', '9 接纳至提交派发', '12 派发至业务开始', '3+4 计算与安装', '5 结果返回'] if zh else [
        '1 Admission', '9 Admission to commit dispatch', '12 Dispatch to business start',
        '3+4 Compute and install', '5 Result delivery']
    colors = ['#2177b8', '#bd6a16', '#7950a1', '#248675', '#c34646']
    keys = ['admission', 'commit_ready', 'apply_dispatch', 'business', 'delivery']
    rows = {}
    for variant in ('H_AFTER', 'JRAFT'):
        r = stages[variant]
        rows[variant] = {k: r[k]['meanMs'] for k in keys if k != 'business'}
        rows[variant]['business'] = r['compute']['meanMs'] + r['install']['meanMs']
        assert abs(sum(rows[variant].values()) - r['e2e']['meanMs']) < 1e-9
    maximum = max(sum(r.values()) for r in rows.values())
    parts = ['<svg xmlns="http://www.w3.org/2000/svg" width="1500" height="650" viewBox="0 0 1500 650">',
             '<rect width="1500" height="650" fill="#f7f9fc"/>',
             '<g font-family="Arial, PingFang SC, sans-serif" fill="#203047">']
    def text(x, y, value, size=18, weight='normal'):
        parts.append(f'<text x="{x}" y="{y}" font-size="{size}" font-weight="{weight}">{html.escape(value)}</text>')
    text(35, 48, '全程差额在哪里：同一请求的顺序分区' if zh else 'Where the E2E gap sits: one request, sequential intervals', 28, 'bold')
    text(35, 84, '诊断样本：每引擎 6144 条；仅画 Mean。各色区间相加等于该诊断全程。' if zh else
         'Diagnostic cohort: 6144 requests per engine; means only. Colored intervals close to diagnostic E2E.', 18)
    text(35, 115, '不是无 agent 全程的归因图；不能把这些比例套到 19.379 / 12.439 ms 的固定负载。' if zh else
         'Not an attribution of agent-free E2E: these shares cannot be applied to the 19.379 / 12.439 ms fixed workload.', 17)
    for index, (variant, name) in enumerate((('H_AFTER', 'HyperRaft'), ('JRAFT', 'JRaft'))):
        y = 162 + index * 80
        text(35, y + 30, name, 23, 'bold')
        x = 220.0
        for key, color in zip(keys, colors):
            width = rows[variant][key] * 1120 / maximum
            parts.append(f'<rect x="{x:.6f}" y="{y}" width="{width:.6f}" height="44" fill="{color}"/>')
            x += width
        text(x + 12, y + 29, f'{sum(rows[variant].values()):.3f} ms', 18, 'bold')
    text(35, 345, '区间（图标见主资源图）' if zh else 'Interval (resource icons in the main resource chart)', 18, 'bold')
    text(770, 345, 'HyperRaft ms', 18, 'bold')
    text(1000, 345, 'JRaft ms', 18, 'bold')
    text(1220, 345, 'H − J ms', 18, 'bold')
    for index, (key, label, color) in enumerate(zip(keys, labels, colors)):
        y = 385 + index * 40
        parts.append(f'<rect x="35" y="{y-16}" width="16" height="16" fill="{color}"/>')
        text(65, y, label)
        h, j = rows['H_AFTER'][key], rows['JRAFT'][key]
        text(770, y, f'{h:.3f}')
        text(1000, y, f'{j:.3f}')
        text(1220, y, f'{h-j:+.3f}')
    text(35, 598, '9 的劣势几乎被 12 的优势抵消；诊断净差主要在 5 和 1。不能只盯第 9 项。' if zh else
         'The gap in 9 is almost offset by 12; the net diagnostic difference is mainly in 5 and 1.', 19, 'bold')
    text(35, 630, '数据：pooled-stages.json。没有把并行磁盘/网络区间或 P99 相加。' if zh else
         'Source: pooled-stages.json. No parallel disk/network intervals or P99 values are added.', 16)
    parts.append('</g></svg>')
    (root / f'sequential.{language}.svg').write_text('\n'.join(parts) + '\n')


def introduction(root, fixed, stages, zh):
    language = 'zh-CN' if zh else 'en'
    qualification = read(root / 'publication', 'qualification.json')
    if qualification['status'] != 'PASS' or qualification['workflowConclusion'] != 'success':
        raise ValueError('publication requires complete independent qualification')
    lines = ['<!-- publication-summary:start -->', '',
             '## 本轮结论：有小幅改善，还没有超过 JRaft' if zh else
             '## Measured conclusion: modest gains, still behind JRaft', '',
             '五个结构改动均已实施；Actions 的 63 组持续负载、12 组冷首笔完成，完整原始包已独立复算。保留旧报告；以下比较均来自本轮同一主机的控制组。' if zh else
             'All five structural changes are implemented. Actions completed 63 sustained cases and 12 cold writes; the complete raw artifact was independently reprocessed. Old reports remain intact. Comparisons below use controls from this same run.', '',
             '报告日期：2026-11-13（Asia/Singapore）；测量日期：2026-11-12 UTC。生产阶段终点 `64754ff`，测量与共同 Benchmark 为 `2d6bd06`。当前生产、构建和 Benchmark Java 输入一致；后续发布修正只涉及报告与离线工具，工作区原有的无关历史文档修改未参与测量。' if zh else
             'Report date: 2026-11-13 (Asia/Singapore); measurement date: 2026-11-12 UTC. Final production checkpoint: `64754ff`; measured source/common harness: `2d6bd06`. Current production, build and benchmark Java inputs match. Later publication changes affect only reports/offline tooling; unrelated pre-existing historical-document edits did not enter the measurement.', '',
             '| '+('负载 / 指标 | 改造前 H | 当前 H | JRaft | 当前 H 对改造前 | 当前 H 对 J |' if zh else
                      'Workload / metric | H before | H final | JRaft | H final vs before | H final vs J |'),
             '|---|---:|---:|---:|---:|---:|']
    for kind in ('fixed-default', 'fixed-history'):
        h0, h, j = (fixed[kind][v] for v in ('H_BEFORE', 'H_AFTER', 'JRAFT'))
        for metric, unit, getter in (
                ('Mean', 'ms', lambda r: r['latency']['meanMs']),
                ('P99', 'ms', lambda r: r['latency']['p99Ms']),
                ('CPU', 'ms/request', lambda r: r['cpuMsPerRequest']),
                ('Heap', 'KiB/request', lambda r: r['allocatedKiBPerRequest'])):
            a, b, c = map(getter, (h0, h, j))
            lines.append(f'| {kind} · {metric} ({unit}) | {a:.3f} | {b:.3f} | {c:.3f} | {pct(b,a):+.2f}% | {pct(b,c):+.2f}% |')
    lines += ['',
              '**不能说五项都提速。** S1 降低了提交排队，但没有兑现整体提速；S2 较一致地改善均值。S3 有负载间取舍。S4 堆分配只减少约 0.36 / 0.46 KiB/请求，普通负载均值几乎不变。S5 普通负载有收益，历史负载的合并均值和 P99 反而变差。完整相邻阶段及三次方向在下文，不能把累积改造当成独立消融。' if zh else
              '**Not all five changes improve performance.** S1 reduces commit queueing without an E2E gain; S2 improves means more consistently. S3 has workload tradeoffs. S4 saves only about 0.36 / 0.46 KiB of heap per request, with nearly unchanged default-workload mean. S5 improves default work but regresses pooled history mean and P99. Adjacent checkpoints and all three trial directions appear below; cumulative changes are not isolated ablations.', '',
              '**第 10 项已经明显改善。** 诊断均值 2.181→0.915 ms，P99 18.178→4.329 ms；逐请求 10+11 也从 3.011→2.084 ms，因此不只是探针把时间移到第 11 项。第 1 项从调用入队到整批被取走仍需 4.003 ms，含入队/取出工作。第 9 项的主要差额在首次发送前：H 7.970、J 2.939 ms。' if zh else
              '**Position 10 has materially improved.** Its diagnostic mean falls 2.181→0.915 ms and P99 18.178→4.329 ms. Per-request 10+11 also falls 3.011→2.084 ms, so this is not merely moving time into position 11. Position 1 still spends 4.003 ms from offer entry to common batch drain, including offer/drain work. Most of the position-9 gap precedes first send: H 7.970 versus J 2.939 ms.', '',
              '**但不能把第 9 项当成全程唯一问题。** 诊断中 9 多 6.001 ms，12 少 5.957 ms，接纳到业务开始只差 0.043 ms。诊断全程净差 26.643 ms，其中结果返回的第 5 项差 22.763 ms，约占 85.44%。这定位了带探针运行的差额；不能把它直接分摊到无 agent 全程差 6.940 ms。' if zh else
              '**Position 9 is not the only E2E problem.** In diagnostics, 9 adds 6.001 ms while 12 saves 5.957 ms; admission-to-business-start differs by only 0.043 ms. Of the 26.643 ms diagnostic E2E gap, result delivery (5) contributes 22.763 ms, about 85.44%. This locates the diagnostic difference; it does not allocate the 6.940 ms agent-free E2E gap.', '',
              f'![{ "诊断全程的互斥顺序分区" if zh else "Exclusive sequential partition of diagnostic E2E"}](sequential.{language}.svg)', '',
              f'[{"本轮逐点根因、物理次数与下一步" if zh else "Run-specific causes, physical counts and next steps"}](findings.{language}.md) · '
              f'[{"最终验收与图形证据" if zh else "Final qualification and visual evidence"}](publication/qualification.json)', '',
              '下面保留全部 1～12、子步骤和冷首笔调用明细。CPU/堆分配是全进程指标；本轮不是跨机器容量或生产 SLA，也没有证明 zero-copy / zero-GC。' if zh else
              'All positions 1–12, child spans and cold method details remain below. CPU/heap counts cover the whole process. This run establishes neither multi-host capacity, a production SLA, nor zero-copy/zero-GC.', '',
              '<!-- publication-summary:end -->', '']
    return '\n'.join(lines)


def publish(root):
    fixed = read(root, 'pooled-fixed.json')
    stages = read(root, 'pooled-stages.json')
    for language, zh in (('zh-CN', True), ('en', False)):
        chart(root, stages, zh)
        delivery_diagram(root, stages, zh)
        path = root / f'README.{language}.md'
        content = path.read_text()
        start, end = '<!-- publication-summary:start -->', '<!-- publication-summary:end -->'
        if start in content:
            a, b = content.index(start), content.index(end) + len(end)
            content = content[:a] + content[b:].lstrip('\n')
        title, rest = content.split('\n', 1)
        content = title + '\n\n' + introduction(root, fixed, stages, zh) + '\n' + rest.lstrip('\n')
        source_link = f'[Mermaid source](flow.{language}.mmd)'
        rendered_link = f' · [SVG](flow.{language}.svg)'
        if (root / f'flow.{language}.svg').is_file() and source_link + rendered_link not in content:
            content = content.replace(source_link, source_link + rendered_link)
        notes = read(root / 'publication', 'position-notes.json')[language]
        if set(notes) != {str(number) for number in range(1, 13)}:
            raise ValueError('all twelve run-specific notes are required')
        for number in range(1, 13):
            start_note = f'<!-- position-evidence:{number}:start -->'
            end_note = f'<!-- position-evidence:{number}:end -->'
            content = re.sub(r'\n*' + re.escape(start_note) + r'.*?' + re.escape(end_note) + r'\n*', '\n\n', content, flags=re.S)
            pattern = rf'(^### {number}\. [^\n]+\n)'
            label = '**本轮实测重点。** ' if zh else '**This run’s evidence.** '
            note = '\n' + start_note + '\n' + label + notes[str(number)] + '\n' + end_note + '\n'
            content, count = re.subn(pattern, lambda match: match.group(1) + note, content, flags=re.M)
            if count != 1:
                raise ValueError(f'expected one position heading: {number}')
        path.write_text(content)
    evidence_path = root / 'evidence.md'
    evidence = evidence_path.read_text()
    evidence = evidence.replace(
        'The workflow conclusion is not asserted here while this report is generated inside that workflow. '
        'Use the linked run and retained JUnit/build logs to determine final CI status. '
        'Passing tests is not a proof of every Raft failure schedule.',
        'Final workflow conclusion: SUCCESS. The complete artifact ZIP digest, JFR/cold qualification, '
        'independent request statistics and rendered inputs have been checked locally. '
        '[Publication qualification](publication/qualification.json) records the exact gates. '
        'Passing tests is not a proof of every Raft failure schedule.')
    evidence = evidence.replace(
        '报告在 Actions 运行中生成，因此这里不预先宣称整个工作流成功。最终 CI 状态与实际 Java 测试数量以运行链接、JUnit 和构建日志为准。',
        '最终工作流 SUCCESS；完整 ZIP 摘要、JFR/冷首笔资格、逐请求统计和渲染输入均已在本地核对。'
        '详见 [最终资格记录](publication/qualification.json)、[实际 JUnit](publication/junit-summary.json) 和 '
        '[153 项门禁](publication/gate-results.md)。889 个 Java 测试记录，0 失败/错误；5 个默认禁用诊断记录由独立 profile 任务覆盖。')
    evidence_path.write_text(evidence)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--report', type=Path, required=True)
    publish(parser.parse_args().report)
