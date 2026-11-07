"""Preserve the full report and expand positions 8, 9 and 12 from offline evidence."""
import argparse
import json
from pathlib import Path
import re
import shutil


def build(source, evidence, output):
    source, evidence, output = map(Path, (source, evidence, output))
    if output.exists():
        raise ValueError('report destination must be new; preserve prior reports')
    shutil.copytree(source, output)
    (output / 'verification.json').rename(output / 'inherited-verification.json')
    for name in ('breakdown.json', 'request-correlation.jsonl.gz'):
        shutil.copyfile(evidence / name, output / name)
    data = json.loads((evidence / 'breakdown.json').read_text())
    if data.get('measuredRun') != '42376878427':
        raise ValueError('presentation is pinned to run 42376878427')
    stats = data['variants']
    old = json.loads((source / 'review-data.json').read_text())
    H, J = 'CANDIDATE_W1', 'J_SHARED'
    def mean(v, key):
        return stats[v][key]['meanMs']
    def pair(v, key):
        a = stats[v][key]
        return f"{a['meanMs']:.3f} / {a['p99Ms']:.3f}"
    def graph(lang, number, hnodes, jnodes):
        lines = ['flowchart LR', '  subgraph H["HyperRaft"]', '    direction TB']
        lines += [f'    H{i}["{t}"]' for i,t in enumerate(hnodes)]
        lines += ['    ' + ' --> '.join(f'H{i}' for i in range(len(hnodes))), '  end',
                  '  subgraph J["JRaft"]', '    direction TB']
        lines += [f'    J{i}["{t}"]' for i,t in enumerate(jnodes)]
        jflow = [i for i in range(len(jnodes)) if not (number in (8, 12) and i == 3)]
        lines += ['    ' + ' --> '.join(f'J{i}' for i in jflow)]
        if number in (8, 12):
            lines += [f'    J{jflow[-1]} -.-> J3']
        lines += ['  end', '  H ~~~ J',
                  '  classDef hyper fill:#edf5ff,stroke:#3278ad,color:#163249',
                  '  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313',
                  '  class '+','.join(f'H{i}' for i in range(len(hnodes)))+' hyper',
                  '  class '+','.join(f'J{i}' for i in range(len(jnodes)))+' jraft']
        focus = {8: [3, 5], 9: [1, 3], 12: [1, 3]}[number]
        lines += ['  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c',
                  '  class ' + ','.join(f'H{i}' for i in focus) + ' focus']
        name = f'breakdown-{number}.{lang}'
        (output / (name+'.mmd')).write_text('\n'.join(lines)+'\n')
        return f'![{number}]({name}.svg)\n\n[Mermaid]({name}.mmd)\n'
    for lang in ('zh-CN', 'en'):
        zh = lang == 'zh-CN'
        pick = lambda a,b: a if zh else b
        def table(rows):
            return '\n'.join('| '+' | '.join(row)+' |' for row in rows)+'\n'
        def comparison(keys):
            rows=[[pick('细分区间','Interval'),'HyperRaft Mean / P99 ms','JRaft Mean / P99 ms',pick('均值差 H−J','Mean gap H−J')],['---','---:','---:','---:']]
            rows += [[label, pair(H,key),pair(J,key),f'{mean(H,key)-mean(J,key):+.3f}'] for key,label in keys]
            return table(rows)
        md=(source/f'final-report.{lang}.md').read_text()
        intro=pick(
            '**细分修订说明。** 本版在原报告基础上细拆第 8、9、12 项，沿用 Actions 42376878427 的原始数据，不是新一轮压测。生产代码仍与测量源 0f960e4 一致；修订前 HEAD 为 11017ae。原报告和旧验证文件保留；本次新增离线关联结果、测量缺口与优化验证方案，见 [细分数据](breakdown.json)、[本次验证](verification.json)。本文旧版整体结论仍为性能采纳 NOT_MET。',
            '**Breakdown refresh.** Positions 8, 9 and 12 are expanded from original Actions run 42376878427, not a new timed run. Production matches measured source 0f960e4; the pre-refresh HEAD is 11017ae. The previous report and its validation are preserved. New offline correlations, missing measurements and experiment plans are in [breakdown data](breakdown.json) and [refresh validation](verification.json). Stable performance adoption remains NOT_MET.')
        pos=md.index('\n');md=md[:pos+1]+'\n'+intro+'\n'+md[pos+1:]
        def replace(n, body):
            nonlocal md
            pattern=rf'(### {n}\. .*?\n)(.*?)(?=\n### {n+1}\. |\n## |\Z)'
            match=re.search(pattern,md,re.S)
            if not match: raise ValueError(f'missing position {n}')
            # Retain the original top comparison and gap summary, replace explanation.
            existing=match.group(2)
            cutoff=existing.index('根因状态：' if zh else 'Root-cause status:') if ('根因状态：' if zh else 'Root-cause status:') in existing else -1
            if cutoff < 0:
                cutoff=existing.index('**')
            prefix=existing[:cutoff]
            md=md[:match.start()]+match.group(1)+prefix+'\n'+body+'\n'+md[match.end():]
        # Position 9: exact serial partition common to both engines.
        body=pick('**9 是测量位置编号，不是第九个串行工序。** 它从“接纳”一直量到“提交派发”。第 8 项在它里面；全程顺序是 **1 → 9 → 12 → 3 → 4 → 5**，且 **2 = 9 + 12**。不能再把 8 加到 9 上。',
                  '**9 is a measurement-position label, not the ninth serial operation.** It runs from admission to commit dispatch and contains position 8. The serial path is **1 → 9 → 12 → 3 → 4 → 5**, with **2 = 9 + 12**. Never add 8 to 9.')+'\n\n'
        keys=[('phase9.beforeSend',pick('9A 接纳→首次发送','9A Accepted→first send')),('phase9.replication',pick('9B 首次发送→首个成功 ACK（就是第 8 项）','9B First send→first successful ACK (position 8)')),('phase9.ackToDispatch',pick('9C 首个成功 ACK→提交派发','9C First successful ACK→commit dispatch'))]
        body+=comparison(keys)+'\n'+pick('三段均值可相加：HyperRaft **14.519 + 13.797 + 4.104 = 32.420 ms**；JRaft **2.408 + 10.605 + 0.072 = 13.085 ms**（显示值有舍入）。P99 必须从同一请求的总区间计算，不能相加。',
                   'The three means are additive: HyperRaft **14.519 + 13.797 + 4.104 = 32.420 ms**; JRaft **2.408 + 10.605 + 0.072 = 13.085 ms**, subject to display rounding. P99 values are not additive.')+'\n\n'
        body+=graph(lang,9,[pick('接纳完成','Accepted'),pick('9A 首次发送前 14.519 ms','9A Before first send 14.519 ms'),pick('9B = 第 8 项 13.797 ms','9B = position 8 13.797 ms'),pick('9C ACK 后至提交派发 4.104 ms','9C ACK to dispatch 4.104 ms'),pick('第 9 项结束：32.420 ms','Position 9 ends: 32.420 ms')],[pick('进入日志管理器','Enter log manager'),pick('9A 首次发送前 2.408 ms','9A Before first send 2.408 ms'),pick('9B = 第 8 项 10.605 ms','9B = position 8 10.605 ms'),pick('9C ACK 后至提交派发 0.072 ms','9C ACK to dispatch 0.072 ms'),pick('第 9 项结束：13.085 ms','Position 9 ends: 13.085 ms')])+'\n'
        body+=pick('**9A 还能拆哪里？** 以下以首次发送为终点，分别取本地 I/O 开始前、本地 I/O 期间、完成后的时间窗交集。它是时间位置划分，不能把“同一时段在写盘”直接说成“全部因磁盘而阻塞发送”。',
                   '**Inside 9A.** Intersect the pre-send window with time before, during and after local I/O. These are chronological intersections; concurrent I/O is not proof that every intersecting nanosecond causally blocked sending.')+'\n\n'
        body+=comparison([('preSend.beforeLocalIo',pick('首次发送前、尚未开始本地 I/O','Before local I/O within pre-send window')),('preSend.localIo',pick('首次发送前、与本地 I/O 重叠','Local I/O overlap within pre-send window')),('preSend.afterLocalIo',pick('本地 I/O 完成后仍未首次发送','After local I/O, before first send'))])+'\n'
        body+=pick(
            '**慢在哪里、为什么、怎么改。** 9A 比 JRaft 多 **12.112 ms**，是第 9 项最大的差额。HyperRaft 即使本地 I/O 已完成，仍平均有 **5.865 ms** 才首次发送；这段应优先区分协议线程未推进、对端窗口未释放、日志读取/组包耗时。JRaft 的已接纳内存日志可支持复制，而本版 HyperRaft 仍保留持久化前缀约束。先补齐“可发送时刻→窗口可用→开始准备→实际发送”的关联，再独立验证有界处理完成回执和 ACK、合并重复复制调度；内存前缀复制要另验 term、截断、失败回收，不能直接放开安全判断。\n\n9C 比 JRaft 多 **4.032 ms**。本轮 HyperRaft 在首个成功 ACK 后没有额外等待本地落盘标记，因此这 **4.104 ms** 是已观测落盘与 ACK 后、提交尚未派发的区间。代码里仍有“上一份提交回执未收取不能再提交”和协议线程推进依赖。JRaft 在复制响应处理里更新 BallotBox，满足条件即可通知 FSMCaller。下一步独立计时回执门槛与调度等待，再测试有界批量收取已完成回执；不能把提交派发移早后第 12 项变长当总收益。JRaft 的 0.072 ms 是本轮 ACK→onCommitted 整段观测，不等于纯 BallotBox CPU。\n\n**已经试过。** 自主存储把 9A 从 17.150 降到 14.519 ms；9C 仅从 4.204 降到 4.104 ms。容量扩展 WIDE 的第 9 项为 34.175 ms。由此只能说本次存储解耦未消除提交派发等待，不能宣布所有批处理/调度方案无效。下列优化均 NOT RUN。',
            '**Slow segments, causes and changes.** 9A contributes **12.112 ms** of the JRaft gap, the largest contribution. HyperRaft still spends **5.865 ms** before first send after local I/O has finished. Separate owner progress, peer-window availability and log preparation here. JRaft can replicate admitted memory logs; this HyperRaft version retains the durable-prefix guard. Correlate send eligibility→window availability→preparation→send, then isolate bounded receipt/ACK collection and coalesced replication scheduling. Replication of admitted memory prefixes requires term, truncation and failure-reclamation validation.\n\n9C contributes **4.032 ms** of the gap. No additional local-durability marker wait follows the first ACK in these HyperRaft samples, so **4.104 ms** remains after both observed prerequisites. An uncollected previous commit receipt and owner progress still gate dispatch. JRaft updates BallotBox during response processing and notifies FSMCaller once eligible. Separate the receipt gate from scheduling before testing bounded receipt collection. Earlier dispatch followed by a larger position 12 is not an E2E gain. JRaft’s 0.072 ms is the observed ACK→onCommitted interval, not pure BallotBox CPU.\n\n**Already tried.** Autonomy reduced 9A from 17.150 to 14.519 ms, but 9C only from 4.204 to 4.104 ms. Capacity-only WIDE measured 34.175 ms for position 9. This rules out claiming that the completed change eliminated dispatch waiting; it does not reject every batching or scheduling approach. Proposed follow-ups remain NOT RUN.')+'\n'
        replace(9,body)
        # Position 8: selected actual HyperRaft ACK peer versus explicit JRaft gaps.
        body=pick('**这项不是纯网络 RTT。** 它包括发出请求、Follower 处理和持久化、返回 ACK、Leader 消费响应。下面 HyperRaft 按首次有效 ACK 的真实副本身份逐请求关联，三轮共 6144 个请求，完整保留。JRaft 的 SEND/ACK 事件没有记录目标/来源副本，不能把“最先完成磁盘”的副本冒充“最先返回有效 ACK”的副本。',
                  '**This is not pure network RTT.** It includes sending, follower processing/persistence, response transport and leader response consumption. HyperRaft’s first effective ACK is linked to its actual peer for all 6144 requests. JRaft SEND/ACK events omit peer identity; the fastest disk must not be substituted for the first successful ACK peer.')+'\n\n'
        names=[('outboundAndReceive',pick('8A 首次发送标记→返回该 ACK 的 Follower 开始处理','8A First send marker→winning follower handler')),('followerQueue',pick('8B Follower 开始处理→开始存储操作','8B Follower handler→storage operation')),('followerPersistence',pick('8C Follower 存储操作→持久化完成','8C Follower operation→durable')),('followerCompletion',pick('8D 持久化完成→准备发送 ACK','8D Durable→ACK publication marker')),('returnAndLeaderConsumption',pick('8E ACK 发送标记→Leader 消费 ACK','8E ACK marker→leader ACK consumption'))]
        rows=[[pick('细分区间','Interval'),'HyperRaft Mean / P99 ms','JRaft'],['---','---:','---']]
        rows += [[label,pair(H,'phase8.'+key),pick('UNKNOWN：缺少 ACK 副本关联及中间标记','UNKNOWN: ACK peer/intermediate markers missing')] for key,label in names]
        body+=table(rows)+'\n'+pick('五段均值之和为 **13.797 ms**。8A 包含向该副本发送较晚的差异、传输、接收排队和协议处理入口；8E 包含 ACK 发布、返回传输、Leader 入队和协议线程消费，不能单独称网络耗时。7/6144 个请求中 Follower 接收标记早于 Leader 的发送后标记；这 7 个请求未丢弃，而是将内部区间与第 8 项观察窗取交集，避免伪造负延迟。',
                  'The five means sum to **13.797 ms**. 8A includes any later send to the winning peer, transport, receive queueing and handler entry. 8E includes publication, return transport, leader enqueueing and owner consumption. Neither is pure network time. For 7/6144 requests, follower receipt precedes the leader’s post-send marker; all are retained and intersected with the observed position-8 window instead of reporting negative latency.')+'\n\n'
        body+=graph(lang,8,[pick('首次发送标记','First-send marker')]+[f'{"8"+chr(65+i)} · {mean(H,"phase8."+key):.3f} ms<br/>'+label.split(' ',1)[1] for i,(key,label) in enumerate(names)]+[pick('首次成功 ACK：合计 13.797 ms','First successful ACK: total 13.797 ms')],[pick('首次发送标记','First-send marker'),pick('发送 / Follower / 返回 / Leader 消费<br/>细分 UNKNOWN：缺少副本关联','Send / follower / return / leader consumption<br/>Split UNKNOWN: peer association missing'),pick('首次成功 ACK：合计 10.605 ms','First successful ACK: total 10.605 ms'),pick('另看全部 Follower 存储样本<br/>排队 1.057 ms；写入 1.721 ms<br/>不能加进 ACK 路径','Separate all-follower storage cohort<br/>Queue 1.057 ms; I/O 1.721 ms<br/>Not additive to the ACK path')])+'\n'
        body+=pick('**现有数据仍能与 JRaft 公平对照的细段。** 每条日志都观察两个 Follower，共 12288 个“请求×副本”样本，不挑快副本，也不排除晚返回副本。下面用于比较 Follower 工作，不是上面获胜 ACK 路径的组成，不能拿它们补齐 JRaft 的 10.605 ms。',
                   '**Follower components available for both engines.** Observe both followers for every entry: 12288 request×follower samples, without selecting fast disks or discarding late followers. This compares follower work, not the selected ACK path, and cannot be added to reconstruct JRaft’s 10.605 ms.')+'\n\n'
        body+=comparison([('allFollowers.queue',pick('Follower 处理入口→存储开始','Follower entry→storage start')),('allFollowers.persistence',pick('Follower 同步存储操作','Follower synchronous storage operation'))])+'\n'
        body+=pick('入口并非完全相同：HyperRaft 在 Follower 协议处理开始打点，JRaft 在日志管理器 appendEntries 入口打点，前面的 RPC 校验不在 JRaft 这段内。即使如此，本轮 HyperRaft 这段 **0.612 ms 低于 JRaft 1.057 ms**，证据不支持把 Follower 存储排队认作已确认慢点。真正已测较慢的是存储操作：**5.144 对 1.721 ms，多 3.423 ms**。两边分别是 HyperRaft 校验/replaceSuffix 持久化路径与 RocksDB appendEntries 同步调用，不能直接认定为同一磁盘设备的纯服务时间。',
                   'Entry boundaries differ: HyperRaft starts at its follower handler; JRaft starts at LogManager.appendEntries, after earlier RPC validation. Even with that limitation, HyperRaft is **0.612 ms versus JRaft 1.057 ms**, so this evidence does not identify follower storage queueing as a confirmed slow segment. The storage-operation span is slower: **5.144 versus 1.721 ms, +3.423 ms**. HyperRaft validation/replaceSuffix and RocksDB appendEntries cover different operations; neither comparison proves an exclusive device-service gap.')+'\n\n'
        body+=pick('**把 HyperRaft 的 8C 再拆开。** 对真正返回首次 ACK 的副本，按同线程、同一存储操作关联同步调用，均值 ms：',
                   '**Inside HyperRaft 8C.** Same-thread force spans within the actual winning follower operation, in mean ms:')+'\n\n'
        costs=[('FORCE_DATA',pick('数据文件同步','Data-file force')),('FORCE_METADATA',pick('元数据文件同步','Metadata-file force')),('FORCE_DIRECTORY',pick('目录同步','Directory force')),('other',pick('其余操作及调度间隙','Other work and scheduling gaps'))]
        body+=table([[pick('组成','Component'),'Mean ms'],['---','---:']]+[[label,f'{mean(H,"winnerPersistence."+k):.3f}'] for k,label in costs])+'\n'
        body+=pick('四段合计 **4.732 ms**。“其余”不是纯 CPU，包含校验、文件/缓存操作、元数据替换及未单独分开的调度；同步调用本身也可能被抢占。JRaft 没有对应 force 内部打点，独立项为 UNKNOWN。',
                   'The four means total **4.732 ms**. “Other” is not pure CPU: it includes validation, file/cache operations, metadata replacement and unsplit scheduling. Force calls can also be preempted. JRaft has no equivalent internal force observations, so corresponding independent costs are UNKNOWN.')+'\n\n'
        body+=pick(
            '**准备好的方案。**\n\n- **8C 存储工作多：优先做。** 先按 Follower 物理批次关联条数、字节、数据/元数据/目录同步次数；单独测试有界合批或复用同一安全持久化边界，保持 ACK 只在规定的持久化完成之后发送。验收看全部 Follower 的同口径存储分布、实际同步次数，以及第 8 项和无探针 E2E；不能只看选中的快副本。任何合并元数据写入都要先明确恢复不变量并做崩溃恢复验证，禁止关同步换成绩。\n- **8E 返回及 Leader 消费长：先拆再改。** 增加 ACK 发布前后、Leader 收包、消息入队、协议线程开始处理的标记；若长在队列驻留，再独立验证有界批量处理同任期成功 ACK 和完成回执。高任期、冲突和控制消息保持原有优先级，验证跨 Group 公平性、低负载 P99、停止和故障。若长在传输，则转查编码/发送队列和实际数据包，不能继续归因协议线程。\n- **8A 尚未独立定位：准备关联。** 两边都记录 peer、term、RPC/requestId、首尾 index，补发送前后和 Follower 收包/处理入口。区分发送较晚、传输、接收排队；验证队列驻留后再选唤醒或批量消费方案。\n\n**试过与没有试过。** 自主消费使获胜副本持久化从 BASE 的 5.120 降到 4.732 ms，但 8A 从 2.821 增至 3.014，8E 从 4.978 增至 5.192 ms；第 8 项整体 13.746→13.797 ms，没有改善。WIDE 为 13.599 ms。把存储自主消费当成“网络/ACK 全链路优化完成”已被本轮否定；上面的独立优化尚未实施（NOT RUN）。',
            '**Prepared experiments.**\n\n- **8C persistence: first optimization target.** Associate follower physical batch sizes/bytes and data/metadata/directory force counts. Isolate bounded coalescing or reuse of a proven durability boundary; ACK must still follow required persistence. Judge the all-follower distribution, actual force counts, position 8 and probe-free E2E, not just the fast selected peer. Coalescing metadata writes requires explicit recovery invariants and crash tests; disabling sync is forbidden.\n- **8E return/leader consumption: split before changing.** Observe ACK publication, leader receive, enqueue and owner handling. If residence dominates, isolate bounded same-term successful ACK/receipt collection while preserving higher-term/conflict/control handling. Verify multi-Group fairness, low-load tails, stop and faults. If transport dominates, investigate encoding/send queues and actual packets instead of attributing it to the owner.\n- **8A unresolved: establish identity.** Record peer, term, RPC/request identity and index range on both engines, with send entry/exit and follower receive/handler markers. Separate later sending from transport and receive queueing before selecting wakeup or batching changes.\n\n**Tried versus untried.** Autonomy reduced winning-follower persistence from BASE’s 5.120 to 4.732 ms, but 8A rose 2.821→3.014 and 8E rose 4.978→5.192 ms. Position 8 stayed 13.746→13.797 ms; WIDE was 13.599 ms. The run rejects claiming that autonomous storage completed network/ACK optimization. The isolated proposals above remain NOT RUN.')+'\n'
        replace(8,body)
        # Position 12: different dependency paths, with an exact common overlap view.
        body=pick('**对，HyperRaft 的 12 包含 10、11；JRaft 没有这两项对应的独立任务。** 第 12 项从提交派发开始，到当前请求业务计算开始结束。它不包括当前请求的第 3 项业务计算，却可以包括“排在前面的请求正在计算”的等待。JRaft 不写本报告所指的独立 commit-index 元数据文件，不等于它不持久化 Raft 日志或任期/投票状态。',
                  '**Yes: HyperRaft position 12 contains 10 and 11; JRaft has no equivalent independent tasks.** Position 12 begins at commit dispatch and ends when this request’s computation begins. It excludes this request’s position-3 computation, but can include waiting while preceding requests compute. JRaft’s absence of this independent commit-index file update does not mean it omits durable Raft logs or term/vote persistence.')+'\n\n'
        hparts=old['detailedEvidence'][H]['phase12']
        labels=[('commitQueueOverlap',pick('12A = 10：提交任务排队','12A = 10: commit storage queue')),('commitIoOverlap',pick('12B = 11：提交元数据持久化','12B = 11: commit metadata persistence')),('commitCallbackOverlap',pick('12C：元数据完成→协议线程记录提交完成','12C: metadata completion→owner commit marker')),('afterCallbackOverlap',pick('12D：协议线程记录→当前业务开始','12D: owner marker→current computation'))]
        body+=table([[pick('HyperRaft 顺序划分','HyperRaft sequential partition'),'Mean ms'],['---','---:']]+[[label,f'{hparts[key]:.3f}'] for key,label in labels])+'\n'
        body+=pick('均值相加为 **3.473 + 2.667 + 3.857 + 5.702 = 15.699 ms**。这些仍是当前请求时间窗的交集；已有 Apply 任务可能直接看见持久化状态，无须等待每一次协议回调，因此不能把图中的每个标记都解释成每条请求必须经过的独占关卡。',
                   'The means sum to **3.473 + 2.667 + 3.857 + 5.702 = 15.699 ms**. These are intersections with each request’s window. An already-running Apply can observe published durable state without waiting for each owner callback, so markers are not universally exclusive per-request prerequisites.')+'\n\n'
        body+=pick('**JRaft 的 11.452 ms 是怎么来的？** 源码顺序是：onCommitted 发布到 FSMCaller 的 Disruptor → 消费者处理并合并提交位置 → 读取日志、推进迭代器、执行前面的请求 → 开始当前请求。日志可以从内存获得，也可能走存储读取；当前记录没有将这两者分开。可以准确量出如下两类时间，但它们不是两段固定先后排列的工序：',
                   '**What makes up JRaft’s 11.452 ms?** Source flow: onCommitted publishes to the FSMCaller Disruptor → consumer processes/coalesces committed progress → log reads, iterator advancement and preceding requests → current request begins. Log lookup may use memory or storage; this recording does not distinguish them. Two exact time categories are available, but they are not two fixed consecutive operations:')+'\n\n'
        body+=comparison([('phase12.previousBusiness',pick('与前面请求的业务计算/安装重叠','Overlap with preceding business computation/install')),('phase12.other',pick('其余：队列/读取/框架处理/调度，未进一步分开','Other: queues/reads/framework/scheduling, unsplit')),('phase12.total',pick('第 12 项总计','Position 12 total'))])+'\n'
        body+=pick('JRaft **4.665 + 6.787 = 11.452 ms**。4.665 ms 是等待区间内状态机实际在执行其他请求业务的重叠，不是当前请求算了 4.665 ms；6.787 ms 不能全归为线程排队或磁盘。HyperRaft 也按相同定义给出 **2.415 + 13.284 = 15.699 ms**；这是另一种划分，不能再与上面的 10/11/12C/12D 相加。HyperRaft 的其他区间比 JRaft 多 6.497 ms，而业务重叠更少，最终总差额是 4.247 ms。',
                   'JRaft **4.665 + 6.787 = 11.452 ms**. The first value is overlap with other requests’ business work, not this request’s computation. The 6.787 ms cannot all be attributed to queueing or disk. The same categories give HyperRaft **2.415 + 13.284 = 15.699 ms**. This alternative partition must not be added to 10/11/12C/12D. HyperRaft’s other category is 6.497 ms larger, while prior-business overlap is smaller, leaving a total gap of 4.247 ms.')+'\n\n'
        body+=graph(lang,12,[pick('提交派发：第 12 项开始','Commit dispatch: position 12 begins')]+[label+f'<br/>{hparts[key]:.3f} ms' for key,label in labels]+[pick('当前业务开始<br/>合计 15.699 ms','Current computation begins<br/>Total 15.699 ms')],[pick('onCommitted：第 12 项开始','onCommitted: position 12 begins'),pick('Disruptor 发布、消费及合并<br/>独立耗时 UNKNOWN','Disruptor publish, consume, coalesce<br/>Independent cost UNKNOWN'),pick('日志读取、迭代、前面请求执行<br/>独立读取/调度耗时 UNKNOWN','Log reads, iteration, preceding requests<br/>Independent read/scheduling cost UNKNOWN'),pick('整个等待窗的两类时间<br/>前面业务重叠 4.665 ms<br/>其他 6.787 ms<br/>不是另外再加的工序','Two categories of the whole wait<br/>Prior business overlap 4.665 ms<br/>Other 6.787 ms<br/>Not additional sequential work'),pick('当前业务开始<br/>合计 11.452 ms','Current computation begins<br/>Total 11.452 ms')])+'\n'
        body+=pick(
            '**明确的慢点和方案。**\n\n- **HyperRaft 12A：3.473 ms。** 相对旧版 0.714 ms 明显变长；有序存储队列中的提交命令可能排在既有 append 后。先记录前方命令数、条数和运行类型，再测试有界合批减少物理写次数、限制单轮连续 append 工作量。不能直接让 commit 越过它依赖的 append；必须保持日志索引/任期及持久化顺序。\n- **HyperRaft 12B：2.667 ms。** 旧版是 2.655 ms，本次未明显恶化；JRaft 没有对应独立写入。候选是安全合并提交元数据更新，但需要恢复语义设计和崩溃验证，不能为了对齐 JRaft 直接删掉。独立写入消失的理论上限也不是可保证的 E2E 收益。\n- **HyperRaft 12C：3.857 ms。** 旧版 1.234 ms；完成后的发布/协议线程收取变长。优先独立验证有界收取多份已完成回执并合并重复检查，观察此段、准入、9C 和全程一起是否下降。\n- **HyperRaft 12D 与 JRaft 的未拆部分：先补对等事件。** 两边记录状态机事件发布、消费开始、合并后的最大索引、每次日志读取开始/结束、迭代进入当前请求。保留发布事件到索引范围的映射，不能把一个批次的队列等待复制成多个可相加工序。若排队长再测调度公平性；若前序工作长再看批次额度；若读取长再测缓存。当前不得宣称这几类已被分别确认。\n\n**已尝试/排除范围。** 本次自主消费把第 12 项从 10.979 增到 15.699 ms；WIDE 是 8.929 ms。提交 I/O 本身基本不变，退步主要落在提交队列和完成收取区间。“自主存储一定使提交后更快”不成立；改 ACK/收取额度、提交队列策略和元数据合并均未独立验证，状态 NOT RUN。',
            '**Specific slow segments and prepared changes.**\n\n- **HyperRaft 12A: 3.473 ms**, up from 0.714 ms. FIFO commits may follow queued appends. Record preceding command counts/entries/types, then isolate bounded coalescing or a bounded consecutive-append quantum. Commit must not overtake dependent appends; preserve index/term and durability ordering.\n- **HyperRaft 12B: 2.667 ms**, versus 2.655 ms previously: little regression. JRaft has no equivalent independent update. Safe commit-metadata coalescing is a candidate requiring recovery design and crash validation, not permission to delete persistence. A removed operation’s theoretical duration is not a guaranteed E2E saving.\n- **HyperRaft 12C: 3.857 ms**, up from 1.234 ms. Publication/owner collection after completion grew. Isolate bounded ready-receipt collection and coalesced checks; judge this span together with admission, 9C and E2E.\n- **HyperRaft 12D and JRaft’s unsplit category: add matched events first.** Observe state-machine event publication/consumption, coalesced maximum index, log-read entry/exit and iterator entry for the current request on both engines. Preserve event-to-index-range mapping; one batch queue wait must not become several additive stages. Test scheduling fairness if residence dominates, batch quantum if preceding work dominates, and cache behavior if reads dominate. Those individual causes are not established yet.\n\n**Tried/rejected scope.** Autonomy increased position 12 from 10.979 to 15.699 ms; WIDE was 8.929 ms. Metadata I/O barely changed; regression lies mainly in commit queueing and completion collection. “Autonomous storage necessarily improves post-commit latency” is unsupported. ACK/collection quotas, commit queue policy and metadata coalescing have not been isolated: NOT RUN.')+'\n'
        body+='\n'+pick('[源码与打点边界](breakdown-method.md) · [逐请求关联](request-correlation.jsonl.gz) · [统计](breakdown.json)', '[Source and observation boundaries](breakdown-method.md) · [Per-request correlation](request-correlation.jsonl.gz) · [Statistics](breakdown.json)')+'\n'
        replace(12,body)
        (output/f'final-report.{lang}.md').write_text(md)
    (output/'README.md').write_text('''# Positions 8, 9 and 12: preserved-run breakdown

[中文报告](final-report.zh-CN.md) / [English report](final-report.en.md)

This refresh retains the complete overview and twelve-position report, expanding
8/9/12 from run 42376878427. No new timed Benchmark or production change.
[Prior report](../2026-11-07-autonomous-storage/final-report.en.md) is unchanged.
[Method](breakdown-method.md), [data](breakdown.json), [verification](verification.json).
The copied review-data.json and inherited-verification.json describe the original
report snapshot; breakdown.json and verification.json describe this enrichment.
''')


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source',required=True)
    parser.add_argument('--evidence',required=True)
    parser.add_argument('--output',required=True)
    a=parser.parse_args()
    build(a.source,a.evidence,a.output)
