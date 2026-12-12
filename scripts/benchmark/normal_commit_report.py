#!/usr/bin/env python3
"""Render matched COMMIT_ONLY controls without mixing probe-free and diagnostic data."""
import argparse
import json
from collections import defaultdict
from pathlib import Path
from normal_commit_wakeup import validate
from normal_repeated_analysis import distribution
from normal_stage_analysis import STAGES
from normal_five_report import ZH, stages_svg, flow_diagram


def render(root, output):
    summary = validate(root)
    output.mkdir(parents=True, exist_ok=True)
    raw, traces = defaultdict(list), defaultdict(list)
    for s in summary['samples']:
        folder = root/s['folder']
        if s['kind']=='diagnostic':
            traces[s['variant']] += [json.loads(line) for line in (folder/'request-stages.jsonl').read_text().splitlines()]
        else:
            result=json.loads((folder/'matrix.json').read_text())
            raw[(s['kind'],s['variant'])] += [r['completedNanos']-r['issuedNanos'] for r in result['driver']['rows']]
    pooled={f'{cell}/{v}':distribution(values) for (cell,v),values in raw.items()}
    stages={v:{k:distribution([r['stages'][k] for r in rows]) if k in rows[0]['stages'] else None
               for k,_,_ in STAGES} for v,rows in traces.items()}
    (output/'review-data.json').write_text(json.dumps(dict(pooled=pooled,stages=stages),indent=2)+'\n')
    for language in ['zh-CN','en']:
        zh=language=='zh-CN'; pick=lambda a,b:a if zh else b
        lines=['# '+pick('普通写入 COMMIT_ONLY 历史配置对比','Normal writes with COMMIT_ONLY and legacy settings'),'',
               f'[Actions {summary["workflow"]["runId"]}](https://github.com/smartscity/HyperRaft/actions/runs/{summary["workflow"]["runId"]})','',
               pick('测量源码：','Measured source: ')+summary['sources']['r5']['commit'],'',
               pick('63 样本，三轮；空历史/预装 4096 历史各 4096 请求，诊断 2048 请求。三副本同 JVM，SHARED 业务，Java 21，1 GiB。两边配置值均为 1 或 2，最多 32 条。H 允许 1 或 2 批，JRaft 1.4.1 允许 2 或 3 批。J 的 49152 限制快照复制。下图选 H2 对 J1，实际窗口占用未知。不是专用硬件容量基线。HyperRaft 收益以 COMMIT_BASE 为分母，JRaft 参数变化引起的排名变化不算 HyperRaft 自身优化。',
                    '63 samples, three rounds: 4096 requests with empty/4096 preloaded history; 2048 diagnostic requests. Three replicas in one JVM, SHARED business, Java 21, 1 GiB. Both use 32 entries. Configuring 1 or 2 permits 1 or 2 batches in H and 2 or 3 in JRaft 1.4.1. J’s 49152 limits snapshot copying. Diagrams compare H2 with J1. Occupancy is unknown. Not a dedicated capacity baseline. Judge HyperRaft gains against COMMIT_BASE; a changed JRaft ranking alone is not a HyperRaft optimization.'),'',
               pick('COMMIT_BASE 去掉上一轮 ACK 优先；WAKE_ONLY 只增加完成唤醒；ORDER_ONLY 只提前提交资格检查；CANDIDATE 合并两项。旧报告不变，本轮控制为比较分母。','COMMIT_BASE removes prior ACK priority; WAKE_ONLY adds completion notification; ORDER_ONLY checks commit eligibility earlier; CANDIDATE combines them. Old reports are preserved; use same-run controls as denominators.'),'',
               '## '+pick('无探针全程','Probe-free E2E'),'',
               '| Cell / variant | Mean / P99 / P99.9 ms | Mean / P99 Δ vs COMMIT_BASE | Round Mean ms |','|---|---:|---:|---|']
        for key,v in pooled.items():
            cell,variant=key.split('/'); b=pooled[cell+'/COMMIT_BASE']
            rounds=[s['issueLatency']['meanMs'] for s in summary['samples'] if s['kind']==cell and s['variant']==variant]
            lines.append('| '+key+' | '+' / '.join(f'{v[q]:.3f}' for q in ('meanMs','p99Ms','p999Ms'))+' | '+
                         ' / '.join(f'{(v[q]/b[q]-1)*100:+.2f}%' for q in ('meanMs','p99Ms'))+' | '+', '.join(f'{x:.3f}' for x in rounds)+' |')
        lines += ['', '## '+pick('十二位置诊断','Twelve diagnostic positions'),'','| '+pick('位置','Position')+' | COMMIT_BASE | WAKE_ONLY | ORDER_ONLY | CANDIDATE W1 | CANDIDATE W2 | JRaft configured 1 |','|---|---:|---:|---:|---:|---:|---:|']
        for i,(key,title,_) in enumerate(STAGES):
            cells=[stages[v][key] for v in ['COMMIT_BASE','WAKE_ONLY','ORDER_ONLY','CANDIDATE_W1','CANDIDATE_W2','J_SHARED']]
            lines.append(f'| {i+1}. {ZH[i] if zh else title} | '+' | '.join('N/A' if v is None else f'{v["meanMs"]:.3f} / {v["p99Ms"]:.3f}' for v in cells)+' |')
        stages_svg(output,language,stages,'CANDIDATE_W2', 'HyperRaft W2 + wake + order')
        diagram=flow_diagram(stages,zh,'CANDIDATE_W2','HyperRaft W2 + wake + order')
        diagram.insert(diagram.index('```',1),'  H ~~~ J')
        lines += ['',f'![Stages](stages.{language}.svg)','',*diagram,'',pick('每格 Mean/P99 ms。2=9+12；其他子阶段有重叠，不能相加十二项或 P99。资源标签不是独占归因，不能把尖峰直接归因于 GC。','Cells are Mean/P99 ms. 2=9+12; other spans overlap. Do not sum twelve stages or percentiles. Resource labels are not exclusive causes; spikes are not automatically GC.'),'',
                  '## '+pick('第 1、9 项分解（各轮均值 ms）','Stages 1 and 9 decomposition (round means, ms)'),'',
                  '| Variant / round | Local→runtime | Runtime→offer | Residence | Extract→reserve | Pre-send | Observed durable+ACK→dispatch |','|---|---:|---:|---:|---:|---:|---:|']
        for s in summary['samples']:
            if 'admission' not in s: continue
            parts=s['admission']['spans']; attr=s['attribution']['meansMs']
            vals=[parts[k]['meanMs'] for k in ['driverToRuntime','serverToOffer','mailboxResidence','extractedToReserved']]+[attr['acceptedToFirstSend'],attr['durableAndAckToCommitDispatch']]
            lines.append(f'| {s["variant"]}/{s["repetition"]} | '+' | '.join(f'{x:.3f}' for x in vals)+' |')
        lines += ['',pick('详细原始交集、窗口、资源、完整请求在 artifact 的 measurement/summary.json 与逐样本文件。上述 durable/ACK 起点不是精确的 future 发布时刻；缩短观测区间不等于已证明唯一原因。','Raw intersections, windows, resources and complete requests are retained in artifact measurement/summary.json and sample files. Observed durability/ACK is not the exact future-publication instant; shorter spans do not prove a unique cause.'),'']
        lines += ['## '+pick('同请求总等待','Same-request joint waiting'),'',
                  '| Variant | Diagnostic E2E Mean / P99 | 1+9+12 Mean / P99 |','|---|---:|---:|']
        for variant, rows in traces.items():
            total=distribution([r['total'] for r in rows])
            joint=distribution([sum(r['stages'][k] for k in ['admission','commit_ready','apply_dispatch']) for r in rows])
            lines.append(f'| {variant} | {total["meanMs"]:.3f} / {total["p99Ms"]:.3f} | {joint["meanMs"]:.3f} / {joint["p99Ms"]:.3f} |')
        lines += ['', '## '+pick('存储槽交集与资源','Storage-slot intersections and resources'),'',
                  '| Variant / round | Pre-send APPEND / COMMIT overlap ms | Admission outside slots ms | Peak flights |',
                  '|---|---:|---:|---:|']
        for sample in summary['samples']:
            if 'replication' not in sample: continue
            r=sample['replication']; w=r['waitIntersections']
            lines.append(f'| {sample["variant"]}/{sample["repetition"]} | {w["preSendStorageAPPEND"]["meanMs"]:.3f} / {w["preSendStorageCOMMIT"]["meanMs"]:.3f} | {w["admissionOutsideStorageSlots"]["meanMs"]:.3f} | {r["peerWindows"]["observedPeakFlights"]} |')
        lines += ['', '| Cell / variant / round | TPS | CPU ms / success | Java allocation KiB / success | GC ms |',
                  '|---|---:|---:|---:|---:|']
        for sample in summary['samples']:
            if sample['kind']=='diagnostic': continue
            r=sample['resourcesDelta']; n=sample['successful']
            cpu=r.get('processCpuNanos'); alloc=r.get('allocatedBytes')
            cpu=f'{cpu/n/1e6:.3f}' if isinstance(cpu,(int,float)) else 'UNKNOWN'
            alloc=f'{alloc/n/1024:.3f}' if isinstance(alloc,(int,float)) else 'UNKNOWN'
            lines.append(f'| {sample["kind"]}/{sample["variant"]}/{sample["repetition"]} | {sample["tps"]:.1f} | {cpu} | {alloc} | {r.get("gcMillis","UNKNOWN")} |')
        lines += ['']
        (output/f'final-report.{language}.md').write_text('\n'.join(lines))


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input',type=Path,required=True);parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args();render(args.input.resolve(),args.output.resolve())
