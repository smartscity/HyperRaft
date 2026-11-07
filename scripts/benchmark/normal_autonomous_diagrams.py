"""Update source-backed left/right diagrams without altering retained reports."""
import json
from pathlib import Path
from normal_pipeline_diagrams import generate as seed


def generate(output, stages, source_commit):
    seed(output, stages, source_commit)
    for lang in ['zh-CN', 'en']:
        zh = lang == 'zh-CN'
        def label(chinese, english):
            return chinese if zh else english
        def span(position, chinese, english):
            from normal_stage_analysis import STAGES
            value = stages['CANDIDATE_W1'][STAGES[position-1][0]]
            return f'{position}. {label(chinese, english)}<br/>{value["meanMs"]:.3f} / {value["p99Ms"]:.3f} ms'
        models = {
            'admission': ([
                label('入口 Disruptor 收集请求', 'Ingress Disruptor collects requests'),
                label('协议线程有剩余条数/字节容量额度就继续接纳', 'Owner admits with remaining entry/byte credits'),
                label('预留逻辑索引并绑定请求<br/>RESERVED：第 1 项结束', 'Reserve logical indices and bind requests<br/>RESERVED: position 1 ends'),
                label('不可变命令进入有界存储队列', 'Immutable commands enter bounded storage queue'),
                label('共享存储线程自己取下一批、合批、落盘', 'Shared storage worker takes, coalesces and persists next commands'),
                label('完成通知交给协议线程<br/>不作为下一批落盘的前置条件', 'Notify protocol owner<br/>Collection is not required for the next write')],
                'H0 --> H1 --> H2 --> H3 --> H4\n    H4 --> H5\n    H4 -->|'+label('继续消费','continue consuming')+'| H4', 'H3,H4'),
            'storage': ([
                label('预留并发布存储命令', 'Reserve and publish storage commands'),
                span(6,'准备 / 有序队列 / 共享调度','Preparation / ordered queue / scheduling'),
                label('存储消费者按既有条数/字节上限合批<br/>这一步未独立计时', 'Storage consumer coalesces within existing limits<br/>Not separately timed'),
                span(7,'日志段同步 / 元数据与目录同步','Segment sync / metadata and directory sync'),
                label('发布完成；存储线程立即继续取下一批', 'Publish completion; storage worker continues consuming'),
                label('协议线程稍后收取回执、释放容量额度', 'Owner later collects receipt and releases credits')],
                'H0 --> H1 --> H2 --> H3 --> H4\n    H4 --> H2\n    H4 -.-> H5','H1,H2,H4'),
            'replication': ([
                label('RESERVED：已接纳并预留索引', 'RESERVED: admitted and indexed'),
                label('存储入队；准备可安全发送的日志<br/>未持久化前缀仍受现有回退限制', 'Enqueue storage; prepare safely sendable logs<br/>Undurable prefixes retain the existing fallback'),
                label('本地日志持久化', 'Local log persistence'),
                span(8,'首次发送 → 首次成功 ACK','First send → first successful ACK'),
                label('满足提交条件，且前次提交回执已收取<br/>无需等整个存储队列空闲', 'Commit eligible; previous commit receipt collected<br/>No need for the entire storage queue to empty'),
                label('COMMIT_SUBMITTED：提交命令入队<br/>队内等待计入第 10/12 项', 'COMMIT_SUBMITTED: enqueue commit command<br/>Queue residence belongs to positions 10/12')],
                'H0 --> H1\n    H1 --> H2 --> H4\n    H1 --> H3 --> H4\n    H4 --> H5','H1,H4,H5'),
            'apply': ([
                label('COMMIT_SUBMITTED：提交命令入队', 'COMMIT_SUBMITTED: enqueue commit'),
                span(10,'前序存储任务 / 调度等待','Preceding storage work / scheduling'),
                span(11,'提交位置元数据持久化','Commit metadata persistence'),
                label('提交状态可见<br/>协议线程收取 / Apply 调度与日志获取<br/>已运行 Apply 可直接观察状态', 'Commit state visible<br/>Owner collection / Apply scheduling and log reads<br/>Running Apply can observe state directly'),
                label('业务计算开始', 'Business computation starts')],
                'H0 --> H1 --> H2 --> H3 --> H4','H1,H2,H3')}
        for name, (labels, edges, focus) in models.items():
            file = output/f'compare-{name}.{lang}.mmd'
            source = file.read_text()
            start, end = source.index('    H0['), source.index('  end')
            source = source[:start]+''.join(f'    H{i}["{text}"]\n' for i,text in enumerate(labels))+'    '+edges+'\n'+source[end:]
            source = '\n'.join(line for line in source.splitlines() if not line.startswith('  class H'))+'\n'
            source += '  class '+','.join('H'+str(i) for i in range(len(labels)))+' hyper\n'
            source += '  class '+focus+' focus\n'
            file.write_text(source)
    provenance = json.loads((output/'jraft-source-review.json').read_text())
    provenance['scope'] = 'JRaft 1.4.1 source provenance retained; HyperRaft now uses bounded autonomous storage consumption. Source structure is not exclusive latency attribution.'
    (output/'jraft-source-review.json').write_text(json.dumps(provenance,indent=2)+'\n')
    old = Path(__file__).resolve().parents[2]/'docs/benchmark/analysis/2026-11-07-current-overview/source-comparison.md'
    comparison = old.read_text()
    comparison = comparison.replace('HyperRaft ReplicaAgent.step stops ordinary inbox draining while ReplicaStorage\nis busy. LeaderAppendFlow derives the next batch index from the storage log and\nrelies on that serialization.',
        'HyperRaft now admits bounded immutable storage commands while APPEND/COMMIT\nwork remains outstanding. LeaderLogReservations owns the logical tail;\nOrderedStorageQueue owns ordered consumption and retained completion credits.\nIts shared worker persists subsequent batches without owner collection between\nthem. Exclusive term/snapshot operations still require a drained queue.')
    comparison = comparison.replace('HyperRaft submits an accepted batch to its shared storage executor. Its',
        'HyperRaft publishes immutable append commands to a bounded queue. A shared\nconsumer coalesces contiguous compatible commands within the existing physical\nbatch limits, and yields after eight physical commands for shared-worker fairness. Its')
    comparison = comparison.replace('HyperRaft can observe allowed ACKs during storage work, but advanceCommit\nreturns while storage is busy. Eligible progress submits an explicit commit\npersistence task. Existing timestamps do not isolate all completion-collection\nand slot-availability costs.',
        'HyperRaft can observe allowed ACKs during storage work and enqueue an eligible\ncommit without waiting for the storage queue to empty. Only one uncollected\ncommit receipt is allowed. Actual commit I/O remains ordered after earlier\ncommands. Replication preparation retains its durable-prefix guard; arbitrary\nreplication of unpersisted prefixes has not been added. Enqueueing commit earlier\ncan move waiting from position 9 into positions 10/12.')
    comparison = comparison.replace('its\nshare of the 1.896 ms gap is not separately measured.', 'its\nshare of the current measured gap is not separately isolated.')
    comparison += '''
## Persistence actions and realized batching

HyperRaft FileLogStorage.append synchronizes segment bytes through LogSegment,
then publishes DurableLogMetadata through AtomicStorageFile: temporary-file write
and force, atomic replacement, and directory force. JRaft uses synchronous
RocksDB WriteBatch. This source-confirmed difference survives autonomous queue
consumption; the individual synchronization costs are not isolated here.

JRaft AppendBatcher has capacity for 256 stable-closure batches and also flushes
at its buffer threshold or end of the consumer batch. HyperRaft physical appends
remain bounded by 32 entries / 49,152 bytes. Matching ingress applyBatch does not
equalize physical batches. The report counts actual leader append calls for both
engines from complete per-index trace coverage, without equating them to forces.

- [LogSegment.append](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogSegment.java)
- [AtomicStorageFile.replace](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/file/AtomicStorageFile.java)
'''
    comparison += '''
## Autonomous consumption evidence

The correctness test withholds all owner collection while multiple physical
append batches finish. Other tests cover ordered commits, entry/byte bounds,
fatal I/O, rejected rescheduling, stop before/during I/O and shared-worker yield.
Completion notification does not control the next disk operation; owner callbacks
still control protocol state and receipts. Logical and durable tails are distinct.

Position 6 is partitioned at SUBMITTED. Candidate queue residence includes prior
I/O, so it must not be labelled exclusively executor wait. Receipt lifetimes can
overlap; their union is occupancy evidence, not the former exclusive busy slot.
Post-append observation markers can race with metadata visibility; signed skew
is retained, and affected nonnegative dispatch statistics are UNKNOWN.

- [OrderedStorageQueue](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java)
- [LeaderLogReservations](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderLogReservations.java)
- [StorageWrite](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/StorageWrite.java)
- [Decisive tests](../../../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/AutonomousStorageConsumptionTest.java)
- [Design and gates](../../../engineering/Normal-Write-Autonomous-Storage-2026-11-07.md)
'''
    (output/'source-comparison.md').write_text(comparison)
