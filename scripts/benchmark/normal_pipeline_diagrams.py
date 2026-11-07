"""Refresh the retained source-comparison templates for the measured pipeline."""
import json
import re
from pathlib import Path
from normal_stage_analysis import STAGES


def generate(output, stages, source_commit):
    repository = Path(__file__).resolve().parents[2]
    old = repository/'docs/benchmark/analysis/2026-11-07-current-overview'
    prior = json.loads((old.parent/'2026-11-05-commit-wakeup/review-data.json').read_text())['stages']
    for language in ['zh-CN', 'en']:
        zh = language == 'zh-CN'
        for name in ['admission', 'delivery', 'storage', 'replication', 'apply']:
            source = (old/f'compare-{name}.{language}.mmd').read_text()
            replacements = {}
            for variant in ['CANDIDATE_W1', 'J_SHARED']:
                for key, _, _ in STAGES:
                    before, after = prior[variant][key], stages[variant][key]
                    if before is not None and after is not None:
                        a = f'{before["meanMs"]:.3f} / {before["p99Ms"]:.3f}'
                        b = f'{after["meanMs"]:.3f} / {after["p99Ms"]:.3f}'
                        replacements[a+' ms'] = b+' ms'
            source = re.sub('|'.join(re.escape(x) for x in replacements), lambda match: replacements[match[0]], source)
            if name == 'admission':
                start = source.index('    H0[')
                end = source.index('  end', start)
                labels = (['新请求进入有界 Disruptor 队列',
                           '上一批存储忙时仍可接纳<br/>最多两批待写；有控制消息则暂停补充',
                           '预留逻辑索引并绑定请求<br/>RESERVED：第 1 项结束',
                           '有界待写队列等存储空闲<br/>这段等待计入第 6/9 项',
                           '按原上限合批后交给存储执行器<br/>实际磁盘操作仍按顺序执行'] if zh else
                          ['Request enters bounded Disruptor mailbox',
                           'Admit while earlier storage is busy<br/>At most two pending batches; control traffic stops refill',
                           'Reserve logical indices and bind requests<br/>RESERVED: position 1 ends',
                           'Bounded pending writes await storage availability<br/>This wait belongs to positions 6/9',
                           'Coalesce within existing limits and submit storage<br/>Actual disk operations remain ordered'])
                source = source[:start]+''.join(f'    H{i}["{label}"]\n' for i,label in enumerate(labels))+'    H0 --> H1 --> H2 --> H3 --> H4\n'+source[end:]
                source = source.replace('class H1,H2 focus', 'class H3,H4 focus')
            if name == 'storage':
                source = source.replace('接纳一批日志', '已预留日志，进入有界待写队列').replace('One admitted log batch', 'Reserved entries in a bounded pending-write queue')
                source = source.replace('准备 / 共享 I/O 线程等待', '待写 / 派发准备 / 共享 I/O 等待').replace('Preparation / shared I/O worker wait', 'Pending writes / preparation / shared I/O wait')
            if name == 'replication':
                label = ('等存储空闲，再合并待写请求<br/>等待与准备计入第 6/9 项' if zh else
                         'Await storage availability; coalesce pending writes<br/>Waiting and preparation lie within 6/9')
                source = source.replace('    H0 --> H1', f'    HP["{label}"]\n    H0 --> HP --> H1')
                source = source.replace('class H4 focus', 'class HP,H4 focus')
            source = source.replace('fill:#eaf7ef,stroke:#31805b,color:#163e2b',
                                    'fill:#fff4e8,stroke:#ca7632,color:#513313')
            source = source.replace('fill:#fff0e9,stroke:#c9683e,color:#692d19',
                                    'fill:#fff0ef,stroke:#c84d42,color:#6e211c')
            (output/f'compare-{name}.{language}.mmd').write_text(source)
    provenance = json.loads((old/'jraft-source-review.json').read_text())
    provenance['reviewedHyperRaftHead'] = source_commit
    provenance['scope'] = 'JRaft 1.4.1 source provenance retained; HyperRaft comparison updated for bounded pipelined admission. Source dependencies are not exclusive timing attribution.'
    (output/'jraft-source-review.json').write_text(json.dumps(provenance,indent=2)+'\n')
    comparison = (old/'source-comparison.md').read_text()
    comparison = comparison.replace('HyperRaft ReplicaAgent.step stops ordinary inbox draining while ReplicaStorage\nis busy. LeaderAppendFlow derives the next batch index from the storage log and\nrelies on that serialization.',
        'HyperRaft now permits bounded ordinary admission during classified APPEND or\nCOMMIT storage work. PendingLeaderAppends owns logical reservations separately\nfrom durable lastIndex; at most two pending batches wait beyond one actual I/O\noperation. LeaderAppendFlow coalesces contiguous pending entries within the\nexisting limits and submits them only when storage is idle.')
    comparison = comparison.replace('HyperRaft submits an accepted batch to its shared storage executor. Its',
        'HyperRaft reserves ahead, then combines pending requests within its existing\nbatch limits and submits one actual batch to the shared storage executor. Its')
    comparison += '\n## S6 Pipeline evidence and boundaries\n\nPosition 6 is RESERVED to IO_BEGIN. It now includes pending-write residence\nand dispatch preparation before SUBMITTED, plus remaining submission and shared\nworker delay afterwards. Existing markers exactly partition each request; neither\npart isolates a pure queue cost. Position 1+9 and E2E determine whether earlier\nadmission saves time or merely moves waiting.\n\n- [PendingLeaderAppends](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/PendingLeaderAppends.java)\n- [Pipeline partition analysis](../../../../scripts/benchmark/normal_pipeline_analysis.py)\n- [Implementation and correctness](../../../engineering/Normal-Write-Pipelined-Admission-2026-11-07.md)\n'
    (output/'source-comparison.md').write_text(comparison)
