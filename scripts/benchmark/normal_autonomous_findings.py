"""Measured admission, commit and receipt evidence for the autonomous experiment."""
from collections import Counter, deque
import json


def queue_evidence(folder, owner, expected):
    events = [json.loads(line) for line in (folder/'stages.jfr.jsonl').open()]
    events = sorted((e for e in events if e.get('type')=='io.hyperraft.NormalWriteProbe'
        and e.get('thread')==owner and (e['stage'].startswith('STORAGE_ENQUEUE_')
        or e['stage']=='STORAGE_COMPLETE')),key=lambda e:e['startNanos'])
    pending, counts, covered = deque(), Counter(), set()
    current = peak = 0
    for event in events:
        if event['stage'].startswith('STORAGE_ENQUEUE_'):
            kind = event['stage'].removeprefix('STORAGE_ENQUEUE_')
            indices = set(range(event['firstIndex'],event['lastIndex']+1)) if kind=='APPEND' else set()
            if covered & indices:
                raise ValueError('duplicate retained append identity')
            covered |= indices
            pending.append(len(indices))
            current += len(indices)
            peak = max(peak,current)
            counts[kind] += 1
        elif pending:
            current -= pending.popleft()
        else:
            return dict(status='UNKNOWN',reason='left-censored queue occupancy')
    if covered != expected:
        raise ValueError('queue occupancy cohort differs from measured requests')
    return dict(status='PASS',retainedAppendEntryHighWater=peak,commands=dict(counts),
        configuredEntries=256,configuredBytes=1048576,
        semantics='Protocol-owner FIFO enqueue/collection observations; count includes queued, running and uncollected appends. Diagnostic capacity is pinned in HyperRaftAccountTarget. Not a physical I/O concurrency count.')


def collect(root, summary, handoffs):
    result = {}
    for variant in ['BASE_W1','WIDE_W1','CANDIDATE_W1']:
        rows = [s for s in summary['samples'] if s['kind']=='diagnostic' and s['variant']==variant]
        assert len(rows)==3 and {r['stages']['correlated'] for r in rows}=={2048}
        avg = lambda getter: sum(getter(row) for row in rows)/len(rows)
        admission = {key:avg(lambda s:s['admission']['spans'][key]['meanMs'])
                     for key in rows[0]['admission']['spans']}
        phase12 = {key:avg(lambda s:s['attribution']['meansMs'][key]) for key in
                   ['commitQueueOverlap','commitIoOverlap','commitCallbackOverlap','afterCallbackOverlap']}
        offset = avg(lambda s:s['attribution']['commitDispatchBeforeAppendMarker']['signedMeanMs'])
        before_send = avg(lambda s:s['attribution']['meansMs']['acceptedToFirstSend'])
        ack = avg(lambda s:s['stages']['stages']['replication']['meanMs'])
        total = avg(lambda s:s['stages']['stages']['commit_ready']['meanMs'])
        local = total-before_send-ack-offset
        if local < -1e-8:
            raise ValueError('invalid phase-9 mean partition')
        result[variant]=dict(admission=admission,phase12=phase12,
            phase9=dict(beforeSend=before_send,sendToAck=ack,localAfterAck=max(0,local),
                        prerequisiteToDispatch=offset),
            appendMarkerRaces=sum(s['attribution']['commitDispatchBeforeAppendMarker']['count'] for s in rows))
        result[variant]['phase6']={key:sum(p['spans'][key]['meanMs'] for p in handoffs
            if p['variant']==variant)/3 for key in ['reservedToSubmitted','submittedToIo']}
        if variant=='CANDIDATE_W1':
            result[variant]['queue'] = []
            for sample in rows:
                folder=root/sample['folder']
                expected={json.loads(line)['index'] for line in (folder/'request-stages.jsonl').open()}
                result[variant]['queue'].append(dict(round=sample['repetition'],
                    **queue_evidence(folder,sample['replication']['ownerThread'],expected)))
    jrows=[s for s in summary['samples'] if s['kind']=='diagnostic' and s['variant']=='J_SHARED']
    result['J_SHARED']=dict(beforeSend=sum(s['attribution']['meansMs']['acceptedToFirstSend'] for s in jrows)/len(jrows))
    return result


def detail(position, evidence, stages, batches, j_batches, zh):
    pick=lambda a,b:a if zh else b
    variants=['BASE_W1','WIDE_W1','CANDIDATE_W1']
    b,w,h=(evidence[v] for v in variants)
    if position==6:
        return [pick(
            f'**本轮已确认的改善。** 预留到发起存储提交由 {b["phase6"]["reservedToSubmitted"]:.3f} 降到 {h["phase6"]["reservedToSubmitted"]:.3f} ms；发起提交到 I/O 则由 {b["phase6"]["submittedToIo"]:.3f} 增到 {h["phase6"]["submittedToIo"]:.3f} ms。两段合计仍明显下降，说明这次既搬移了等待，也确实缩短了第 6 项。后段增加包含自主队列中已有任务，不等于共享线程池变慢。',
            f'**Confirmed improvement.** Reservation to submission initiation fell from {b["phase6"]["reservedToSubmitted"]:.3f} to {h["phase6"]["reservedToSubmitted"]:.3f} ms; initiation to I/O rose from {b["phase6"]["submittedToIo"]:.3f} to {h["phase6"]["submittedToIo"]:.3f} ms. Their total still fell substantially: waiting both moved and decreased in position 6. The latter span includes preceding autonomous-queue work, not exclusively shared-executor delay.'),'']
    if position==7:
        def physical(items,variant):
            selected=[x for x in items if x['variant']==variant]
            count=sum(x['batches'] for x in selected)
            return count,sum(x['entries'] for x in selected)/count
        bn,be=physical(batches,'BASE_W1');hn,he=physical(batches,'CANDIDATE_W1');jn,je=physical(j_batches,'J_SHARED')
        text=pick(
            f'**本轮实际批次。** 同样 6144 条日志，HyperRaft 物理 append 从 {bn} 次增到 {hn} 次（{(hn/bn-1)*100:+.2f}%），每批从 {be:.2f} 降到 {he:.2f} 条。JRaft 实际是 {jn} 次、每批 {je:.2f} 条。新版消费端虽能合批，却没有维持旧版的实际批次大小；这会重复执行更多次每批持久化路径。它解释工作量的增加，但不能单独量化所有延迟退步。',
            f'**Realized batches.** For the same 6144 entries, HyperRaft physical appends increased from {bn} to {hn} ({(hn/bn-1)*100:+.2f}%), with {be:.2f}→{he:.2f} entries per batch. JRaft made {jn} calls averaging {je:.2f} entries. Consumer coalescing did not preserve BASE’s realized batch size, so the per-batch persistence path executes more often. This establishes added work, not its exclusive contribution to all latency regressions.')
        if je < he:
            text += ' '+pick('本轮 JRaft 的实际批次比新版 HyperRaft 更小，不能把它的较低持久化耗时解释为“只是批次更大”。',
                             'JRaft’s realized batches were smaller than the candidate’s; larger batches cannot explain its lower persistence latency here.')
        return [text,'']
    if position==1:
        lines=[pick('**本轮具体定位。** 下表是第 1 项的逐请求四段划分，单位 ms，仅列均值。',
                    '**Measured localization.** Four exact per-request parts of position 1, in mean milliseconds.'),'',
               '| '+pick('区间','Interval')+' | BASE | WIDE | CANDIDATE |','|---|---:|---:|---:|']
        for key,title in [('driverToRuntime',pick('驱动→服务入口','Driver→server entry')),
                          ('serverToOffer',pick('入口→入队','Server entry→mailbox publication')),
                          ('mailboxResidence',pick('入口队列驻留','Ingress mailbox residence')),
                          ('extractedToReserved',pick('取出→预留完成','Extraction→reservation'))]:
            lines.append('| '+title+' | '+' | '.join(f'{evidence[v]["admission"][key]:.3f}' for v in variants)+' |')
        queue=h['queue']
        if all(q['status']=='PASS' for q in queue):
            peaks='/'.join(str(q['retainedAppendEntryHighWater']) for q in queue)
            share=h['admission']['mailboxResidence']/stages['CANDIDATE_W1']['admission']['meanMs']*100
            commands=sum(q['commands']['APPEND'] for q in queue)
            old=sum(x['batches'] for x in batches if x['variant']=='BASE_W1')
            lines += ['',pick(
                f'新版主要仍在等协议线程从入口队列取请求：驻留 {h["admission"]["mailboxResidence"]:.3f} ms，占第 1 项 {share:.2f}%。单是这段驻留，已经超过 JRaft 整个第 1 项的 {stages["J_SHARED"]["admission"]["meanMs"]:.3f} ms，不能只用计时终点不同来解释现存入口等待。存储容量并未耗尽：三轮存储待处理及待收取条数峰值只有 {peaks}，上限为 256；64 个在途请求的固定 29 字节负载加记录开销也远低于 1 MiB。继续扩容没有解决这个已测等待的依据。',
                f'The candidate still mostly waits for owner-side ingress extraction: {h["admission"]["mailboxResidence"]:.3f} ms, {share:.2f}% of position 1. This residence alone exceeds JRaft’s entire {stages["J_SHARED"]["admission"]["meanMs"]:.3f}-ms position 1, so differing endpoints cannot explain away the remaining ingress wait. Storage capacity was not exhausted: retained-entry peaks were {peaks} against 256. The fixed 29-byte payload plus record overhead for 64 inflight requests is also far below 1 MiB. More capacity is not supported as the remedy for this measured wait.'),'',pick(
                f'源码中，忙碌路径每轮最多收取一份存储回执、处理一个允许的 ACK；副本消息或控制操作队列尚有消息时，drainAhead 不取新请求。新版这 6144 条请求产生 {commands} 份 append 回执，旧版按物理批次仅需 {old} 次 append 完成回调。合批后的 I/O 可以继续，协议线程的工作量和入口消费限制仍然存在。回执数量及队列驻留已测到；这些限制分别占了多少毫秒尚未独立计时，不能把全部差额归为锁或 JVM。下一步先记录不取请求的具体理由，再分别验证有界批量收取完成回执，以及同任期 ACK 的公平处理；更高任期和控制操作仍必须优先。',
                f'The busy path collects at most one storage receipt and one eligible ACK per owner pass; pending peer/control messages prevent drainAhead from extracting appends. The candidate produced {commands} append receipts for 6144 requests, versus {old} append completion callbacks at physical-batch granularity in BASE. Autonomous I/O preserves these owner-side workloads and admission guards. Receipt counts and residence are measured; their individual millisecond contributions are not isolated. Record exact skip reasons, then separately test bounded completion collection and fair same-term ACK handling while preserving higher-term/control priority.'),'']
        return lines
    if position==9:
        lines=[pick('**本轮收益来自哪里。** 用同一请求的连续时间点拆开第 9 项，均值 ms。',
                    '**Where the measured gain came from.** Sequential timestamps partition position 9 for the same requests, in mean ms.'),'',
               '| '+pick('区间','Interval')+' | BASE | WIDE | CANDIDATE |','|---|---:|---:|---:|']
        for key,title in [('beforeSend',pick('接纳→首次发送','Accepted→first send')),
                          ('sendToAck',pick('首次发送→首个成功 ACK','First send→first successful ACK')),
                          ('localAfterAck',pick('ACK 后额外等本地完成标记','Additional local-marker wait after ACK')),
                          ('prerequisiteToDispatch',pick('落盘与 ACK 均已观测→提交派发','Observed durability and ACK→commit dispatch'))]:
            lines.append('| '+title+' | '+' | '.join(f'{evidence[v]["phase9"][key]:.3f}' for v in variants)+' |')
        lines += ['',pick(
            f'本轮第 9 项变短，主要对应首次发送前的等待下降：{b["phase9"]["beforeSend"]:.3f}→{h["phase9"]["beforeSend"]:.3f} ms。真正“条件已经满足但尚未派发”的部分仍为 {h["phase9"]["prerequisiteToDispatch"]:.3f} ms，旧版是 {b["phase9"]["prerequisiteToDispatch"]:.3f} ms，几乎没有消除。代码仍要求协议线程推进，并且上一份 commit 回执未收取时不能再次提交。下一步应把这两类阻止派发的原因分别计时，而非直接继续加深存储队列。本轮 W1 没有 append 结束标记竞态；有竞态时最后一段只能作为有符号观测偏移解释。',
            f'The shorter position 9 mainly corresponds to less pre-send waiting: {b["phase9"]["beforeSend"]:.3f}→{h["phase9"]["beforeSend"]:.3f} ms. Waiting after observed prerequisites remains {h["phase9"]["prerequisiteToDispatch"]:.3f} ms versus {b["phase9"]["prerequisiteToDispatch"]:.3f} ms in BASE; it was barely reduced. Owner progress is still required, and an uncollected previous commit receipt blocks a new commit. Time those two dispatch impediments separately instead of deepening the storage queue. W1 has no append-marker races here; with races the last part is only a signed observation offset.'),'']
        lines += [pick(
            f'与 JRaft 对比，接纳到首次发送为 {h["phase9"]["beforeSend"]:.3f} 对 {evidence["J_SHARED"]["beforeSend"]:.3f} ms。这个区间的差额比单看网络往返更大。HyperRaft 的发送准备仍受持久化前缀和协议线程推进限制，JRaft 可从已接纳的内存日志准备复制。需要分别关联实际消息批次、复制窗口是否可用，以及日志何时变得可发送；当前证据不能把全部差额单归前缀限制。',
            f'Against JRaft, accepted-to-first-send is {h["phase9"]["beforeSend"]:.3f} versus {evidence["J_SHARED"]["beforeSend"]:.3f} ms, a larger gap than the observed round trip alone. HyperRaft preparation retains durable-prefix and owner-progress dependencies; JRaft can prepare replication from admitted memory logs. Correlate actual message batches, available replication windows and send eligibility separately. The entire gap is not exclusively attributed to the prefix guard.'),'']
        return lines
    if position==12:
        lines=[pick('**退步发生在哪里。** 对同一请求的第 12 项取时间窗交集，下面四段均值可以相加；它们不是四种独占硬件成本。',
                    '**Where the regression occurred.** Intersections with each request’s position-12 window yield four additive means, not four exclusive hardware costs.'),'',
               '| '+pick('区间（均值 ms）','Interval (mean ms)')+' | BASE | WIDE | CANDIDATE |','|---|---:|---:|---:|']
        for key,title in [('commitQueueOverlap',pick('提交派发→开始写提交元数据','Commit dispatch→metadata I/O start')),
                          ('commitIoOverlap',pick('提交元数据持久化','Commit metadata persistence')),
                          ('commitCallbackOverlap',pick('元数据完成→协议线程记录提交完成（含状态发布）','Metadata completion→owner commit marker (including publication)')),
                          ('afterCallbackOverlap',pick('协议线程收取→业务开始','Owner collection→business start'))]:
            lines.append('| '+title+' | '+' | '.join(f'{evidence[v]["phase12"][key]:.3f}' for v in variants)+' |')
        lines += ['',pick(
            f'提交元数据本身几乎没变：{b["phase12"]["commitIoOverlap"]:.3f}→{h["phase12"]["commitIoOverlap"]:.3f} ms。明显增长的是前面的提交队列（{b["phase12"]["commitQueueOverlap"]:.3f}→{h["phase12"]["commitQueueOverlap"]:.3f} ms）和后面的完成收取（{b["phase12"]["commitCallbackOverlap"]:.3f}→{h["phase12"]["commitCallbackOverlap"]:.3f} ms）。因此不能把整个退步说成磁盘变慢或业务计算变慢。存储队列保持 FIFO，提交可能排在既有 append 后面；完成回执也按顺序由协议线程逐次收取。先独立验证有界收取多份已完成回执、合并重复的提交检查和复制调度，同时保留逐请求回执及任期/失败边界，再研究提交任务排队策略。',
            f'Metadata I/O barely changed: {b["phase12"]["commitIoOverlap"]:.3f}→{h["phase12"]["commitIoOverlap"]:.3f} ms. Growth lies in commit queueing ({b["phase12"]["commitQueueOverlap"]:.3f}→{h["phase12"]["commitQueueOverlap"]:.3f} ms) and completion collection ({b["phase12"]["commitCallbackOverlap"]:.3f}→{h["phase12"]["commitCallbackOverlap"]:.3f} ms). Calling the entire regression slower disk or computation is unsupported. FIFO commits can follow queued appends; the owner also collects receipts one at a time in order. First isolate bounded collection of ready receipts and coalesced commit checks/replication scheduling, preserving every receipt and term/failure boundaries, then investigate commit queue policy.'),'']
        return lines
    return []
