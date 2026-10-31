"""Publish two locale views of one validated v2 summary in a new directory."""
import json
from pathlib import Path
from normal_stage_analysis import STAGES
from normal_stage_locale import STAGE_ZH, metric_zh, translate_svg
from normal_stage_report import label, render_svg
from normal_stage_resources import render_resource_svg


BOUNDARIES = [
    ('Submission to HyperRaft index reservation or JRaft LogManager entry; includes upstream admission/batching.',
     '从请求提交到 HyperRaft 索引预留或 JRaft LogManager 入口，包含此前的准入与攒批。'),
    ('Acceptance to business computation start: the parent consensus/Apply interval.',
     '从日志接纳到业务计算开始，是共识与 Apply 调度的父区间。'),
    ('Shared account computation elapsed time; not exclusive CPU time.',
     '共享账户实现的业务计算区间，不是独占 CPU 时间。'),
    ('Immutable state installation includes heap allocation and cumulative receipt/outbox copies.',
     '不可变状态安装包含堆分配，以及累计回执和 outbox 的复制。'),
    ('Installation to driver-observed completion includes result handling, native progress and polling.',
     '状态安装至压测端观察完成，包含结果处理、原生进度推进与轮询。'),
    ('Acceptance to synchronous storage invocation, including setup/locks and queueing.',
     '日志接纳至同步存储调用，包含准备、锁与排队。'),
    ('Full synchronous append method, not pure device latency; batch latency is attributed to every covered request.',
     '完整同步追加方法耗时，不等于纯设备延迟；批次耗时归属该批覆盖的每个请求。'),
    ('First send to first successful covering ACK includes transport, follower persistence and callback scheduling. Pure wire time is not isolated.',
     '首次发送至首次成功覆盖该日志的 ACK，包含传输、Follower 持久化与回调调度，尚未拆出纯网络时间。'),
    ('HyperRaft COMMIT_SUBMITTED versus JRaft FSMCaller.onCommitted entry: native handoff boundaries, not identical commit algorithms.',
     'HyperRaft COMMIT_SUBMITTED 对应 JRaft FSMCaller.onCommitted 入口：这是原生提交交接边界，不表示提交算法完全相同。'),
    ('HyperRaft commit-storage queue. JRaft has no equivalent independent committed-index file publication on this path.',
     'HyperRaft 提交元数据存储排队。JRaft 此路径没有对应的独立提交索引文件发布步骤。'),
    ('HyperRaft commit-metadata persistence; nested inside commit-dispatch-to-Apply. N/A is not zero consensus cost.',
     'HyperRaft 提交元数据持久化，嵌套在提交派发至 Apply 区间。不适用并不表示共识零开销。'),
    ('Commit dispatch to business computation includes scheduling/read/decode; HyperRaft additionally includes commit storage work.',
     '提交派发至业务计算开始，包含调度、读取和解码；HyperRaft 还包含提交元数据存储工作。'),
]


def publish(summary, output, run_id, evidence_link, old_report_link):
    if summary.get('status') != 'COMPLETE' or summary.get('problems'):
        raise ValueError('only a complete validated summary can be published')
    cases = summary.get('cases', [])
    if len(cases) != 4 or any(c.get('environment', {}).get('measurementVersion') != 'normal-account-stages-v2'
            or c['environment'].get('recordingProfile') != 'explicit-stage-events-no-async-sampling' for c in cases):
        raise ValueError('corrected stage-only recording v2 is required')
    root = Path(output)
    root.mkdir(parents=True, exist_ok=False)
    pairs = summary['pooled']
    render_resource_svg(root / 'resource-flow.en.svg', pairs)
    render_svg(root / 'stage-comparison.en.svg', pairs)
    for name in ('resource-flow', 'stage-comparison'):
        translate_svg(root / f'{name}.en.svg', root / f'{name}.zh-CN.svg')
    for lang in ('en', 'zh-CN'):
        zh = lang == 'zh-CN'
        def t(en, cn):
            return cn if zh else en
        def title(key):
            value = next(name for k, name, _ in STAGES if k == key)
            return STAGE_ZH[value] if zh else value
        def duration(value):
            if 'meanMs' not in value:
                return t('N/A: no separate commit-index file', '不适用：无独立提交索引文件')
            return metric_zh(label(value)) if zh else label(value)
        h, j = pairs['HYPERRAFT'], pairs['JRAFT']
        lines = [t('# Ordinary writes: corrected stage benchmark', '# 普通写入：修正录制后的阶段 Benchmark'), '',
            t('**COMPLETE — bounded hosted diagnostic; not a formal capacity baseline.**',
              '**已完成：有明确预算的托管环境诊断，不是正式容量基线。**'), '',
            t('This run fixes the recorder, not the HyperRaft write algorithm. The previous contaminated report is preserved.',
              '本次修正的是录制方式，没有优化 HyperRaft 的写入算法。此前受干扰的报告完整保留。'), '',
            f"{t('Measured source', '实测源码版本')}: `{summary['source']['commit']}`. "
            f"[GitHub Actions {run_id}](https://github.com/smartscity/HyperRaft/actions/runs/{run_id})", '',
            f"[{t('Raw evidence and validation', '原始证据与校验记录')}]({evidence_link}) · "
            f"[{t('Preserved old report (rejected comparison)', '保留的旧报告（对比不被接受）')}]({old_report_link})", '',
            t('## Whole request', '## 全程耗时'), '',
            t('| Engine | Complete requests | Mean / P50 / P99 |', '| 引擎 | 完整请求数 | 平均值 / P50 / P99 |'),
            '|---|---:|---|']
        for engine, p in pairs.items():
            lines.append(f"| {engine} | {p['count']}/{p['count']} | {duration(p['total'])} |")
        mean_lower = min(pairs, key=lambda engine: pairs[engine]['total']['meanMs'])
        p99_lower = min(pairs, key=lambda engine: pairs[engine]['total']['p99Ms'])
        lines += ['', t(f'Observed lower mean: **{mean_lower}**. Observed lower P99: **{p99_lower}**.',
                        f'本轮平均耗时较低：**{mean_lower}**；P99 较低：**{p99_lower}**。')]
        lines += ['', t(
            f"In this run, HyperRaft/JRaft mean latency ratio is {h['total']['meanMs']/j['total']['meanMs']:.3f}. "
            'This is an observation under the conditions below, not an architectural or production-capacity ranking.',
            f"本轮 HyperRaft / JRaft 的全程平均耗时比为 {h['total']['meanMs']/j['total']['meanMs']:.3f}。"
            '这只描述下列条件下的实测，不代表架构优劣或生产容量排名。'), '',
            t('## Where the mean difference appears', '## 平均耗时差在哪里'), '',
            t('| Additive interval | HyperRaft minus JRaft (ms) |',
              '| 可相加区间 | HyperRaft 减 JRaft（毫秒） |'), '|---|---:|']
        for key in ('admission', 'commit_ready', 'apply_dispatch', 'compute', 'install', 'delivery'):
            delta = h['stages'][key]['meanMs'] - j['stages'][key]['meanMs']
            lines.append(f'| {title(key)} | {delta:+.3f} |')
        delta = h['total']['meanMs'] - j['total']['meanMs']
        lines += [f'| **{t("Whole request", "全程")}** | **{delta:+.3f}** |', '',
            t('Positive means HyperRaft takes longer. This locates elapsed-time differences; it does not prove their cause. '
              'Commit-dispatch-to-Apply includes queues, reads/decoding, scheduling, and HyperRaft commit storage. '
              'It must not be relabeled as pure disk, network, or GC time. P99 is a separate comparison from the mean.',
              '正数表示 HyperRaft 更慢。这张表定位耗时差发生的区间，不证明原因。'
              '提交派发至 Apply 包含排队、读取/解码、调度及 HyperRaft 的提交存储，'
              '不能直接改称纯磁盘、网络或 GC 耗时。P99 与均值应分别比较。'), '',
            t('## Resource flow: left HyperRaft, right JRaft', '## 资源流程：左 HyperRaft，右 JRaft'), '',
            f'![{t("Resources and stage durations", "资源与阶段耗时")}]'
            f'(resource-flow.{lang}.svg)', '',
            t('Blue: network; orange: disk; green: heap; teal: CPU; gray: queues; purple: P99 and possible cross-stage jitter.',
              '蓝色：网络；橙色：磁盘；绿色：堆内存；青色：CPU；灰色：排队；紫色：P99 及可能跨阶段发生的抖动。'), '',
            t('ACK spans include follower disk and scheduling. Disk spans include software/locks. Heap-copy spans include CPU and allocation. '
              'These are overlapping resource roles, not exclusive network/disk/RAM service times. A high P99 is not proof of GC.',
              'ACK 区间包含 Follower 落盘与调度；磁盘方法区间包含软件和锁；堆复制区间包含 CPU 与分配。'
              '资源参与可能重叠，不能解释为网络、磁盘、内存的独占耗时。高 P99 不是 GC 致因证明。'), '',
            t('## Additive main flow', '## 可相加的主流程'), '',
            t('Means along one column add to total mean. P50/P99 never add. Nested storage/replication spans must not be added again.',
              '同一列的各阶段平均值可相加为全程均值。P50/P99 不可相加；嵌套的存储和复制区间不能重复累加。'), '',
            '```mermaid', 'flowchart LR']
        keys = ('admission', 'commit_ready', 'apply_dispatch', 'compute', 'install', 'delivery')
        for prefix, engine in (('H', 'HYPERRAFT'), ('J', 'JRAFT')):
            p = pairs[engine]
            lines += [f'    subgraph {prefix}["{engine} — {t("WHOLE REQUEST", "全程耗时")}: {duration(p["total"])}"]',
                      '        direction TB']
            for i, key in enumerate(keys, 1):
                lines.append(f'        {prefix}{i}["{i}. {title(key)}<br/>{duration(p["stages"][key])}"]')
            lines += ['        ' + ' --> '.join(f'{prefix}{i}' for i in range(1, 7)), '    end']
        lines += ['    H ~~~ J', '```', '', t('## All 12 measured positions', '## 全部 12 个测量位置'), '',
            f'![{t("Paired stage chart", "阶段耗时对照图")}](stage-comparison.{lang}.svg)', '',
            t('| Position | HyperRaft mean / P50 / P99 | JRaft mean / P50 / P99 |',
              '| 位置 | HyperRaft 平均值 / P50 / P99 | JRaft 平均值 / P50 / P99 |'), '|---|---|---|']
        for i, (key, _, additive) in enumerate(STAGES, 1):
            name = title(key) + ('' if additive else t(' (overlap detail)', '（重叠细节）'))
            lines.append(f'| {i}. {name} | {duration(h["stages"][key])} | {duration(j["stages"][key])} |')
        lines += ['', t('## Measurement boundaries', '## 测量边界'), '']
        for i, ((key, _, _), (en, cn)) in enumerate(zip(STAGES, BOUNDARIES), 1):
            lines.append(f'{i}. **{title(key)}**: {t(en, cn)}')
        lines += ['', t('## Conditions and interpretation limits', '## 条件与解释边界'), '',
            t('- H/J/J/H order; each case has a separate 5 s warmup fleet and a fresh 10 s measured fleet.',
              '- 顺序为 H/J/J/H；每组使用独立的 5 秒预热集群，再创建全新集群计时 10 秒。'),
            t('- Three replicas in one JVM on a hosted runner; one Group, 64 inflight, one request per entry. Client RPC is excluded.',
              '- 托管 runner 上同 JVM 三副本；一个 Group、64 个在途请求、一条日志对应一个请求。不含客户端 RPC。'),
            t('- Native durability and committed Leader Apply remain required. Acknowledged histories and replica agreement must pass.',
              '- 保持原生持久化与已提交 Leader Apply 的成功语义；确认历史和副本一致性必须通过。'),
            t('- Stage-only JFR v2 excludes the asynchronous profile. No sampled events, signal-handler events or nonempty native dumps may pass the gate.',
              '- 阶段专用 JFR v2 不使用异步采样配置。门禁拒绝采样事件、信号处理线程事件以及非空原生转储。'),
            t('- The driver parks for a requested 0.1 ms per poll; real scheduling delays are included in observed latency.',
              '- 压测端每轮请求休眠 0.1 毫秒；实际调度延迟包含在观测耗时内。'),
            t('- Receipt/outbox copies grow with history. Equal-duration samples complete different request counts and are not fixed-state microbenchmarks.',
              '- 回执/outbox 复制随历史增长；同样的计时长度产生不同请求数，因此并非固定状态微基准。'),
            t('- JVM/OS jitter, locks and recorder overhead can stretch any stage. Per-request causal attribution is NOT_MEASURED.',
              '- JVM/系统抖动、锁及录制开销均可能拉长阶段耗时；逐请求因果归因尚未测量。'),
            t('- formalComparison=NOT_COMPARABLE; baselineEstablished=false. Do not compare the old contaminated timing as a performance gain.',
              '- formalComparison=NOT_COMPARABLE；baselineEstablished=false。不得把旧受干扰数据与本轮的变化当成性能提升。'), '',
            t('## Individual samples', '## 各次样本'), '',
            t('| Order | Engine | Requests | TPS | Mean latency ms |', '| 次序 | 引擎 | 请求数 | TPS | 平均耗时（毫秒） |'),
            '|---:|---|---:|---:|---:|']
        for c in cases:
            lines.append(f"| {c['order']} | {c['engine']} | {c['result']['successful']} | "
                         f"{c['result']['requestsPerSecond']:.3f} | {c['stages']['total']['meanMs']:.3f} |")
        env = cases[0]['environment']
        lines += ['', t('Environment fingerprint', '环境指纹') + f": `{env.get('environmentFingerprint', 'UNKNOWN')}`.", '',
                  t('The Chinese and English reports and figures use the same summary and identical numerical values.',
                    '中文与英文报告、图表均来自同一份统计摘要，数值完全一致。')]
        (root / f'report.{lang}.md').write_text('\n'.join(lines) + '\n')


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--summary', required=True)
    parser.add_argument('--output', required=True)
    parser.add_argument('--run-id', required=True, type=int)
    parser.add_argument('--evidence-link', required=True)
    parser.add_argument('--old-report-link', required=True)
    args = parser.parse_args()
    publish(json.loads(Path(args.summary).read_text()), args.output, args.run_id,
            args.evidence_link, args.old_report_link)
