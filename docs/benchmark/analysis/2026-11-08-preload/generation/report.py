"""Evidence-bound bilingual A/S/B report; all numbers come from qualified receipts."""
import json,sys
from pathlib import Path

root=Path(sys.argv[1]).resolve()
d=json.loads((root/'preload-summary.json').read_text())
variants={'cold-control':'A','startup-default':'S','explicit-preload':'B'}
dirs={'A':'A-cold','S':'S-default','B':'B-preload'}
keys=['admission','consensus_apply','compute','install','delivery','storage_queue','storage_io','replication','commit_ready','commit_queue','commit_io','apply_dispatch']
names=[('准入','Admission'),('接纳至业务 Apply','Accepted to business Apply'),('业务计算','Business computation'),('状态安装','State installation'),('结果返回 / 观察','Result delivery / observation'),('日志任务准备与排队','Log preparation and queue'),('Leader 日志持久化','Leader log persistence'),('首次发送至 ACK','First send to ACK'),('接纳至提交派发','Accepted to commit dispatch'),('提交任务准备与排队','Commit preparation and queue'),('提交位置持久化','Commit position persistence'),('提交派发至业务 Apply','Commit dispatch to business Apply')]
def s(v,e,p='diagnostic',t=1):
 return next(x for x in d['samples'] if (variants[x['variant']],x['engine'],x['profile'],x['trial'])==(v,e,p,t))
def ms(n):return 'N/A' if n is None else f'{n/1e6:.3f}'
def delta(new,old):return 'N/A' if new is None or old is None else f'{(new-old)/1e6:+.3f} ms / {(new-old)/old*100:+.2f}%'
def metric(x,k):
 if k=='e2e':return x['e2eNanos']
 if k=='1.4':return next((r['durationNanos'] for r in x['atomic']['regions'] if r['id']=='1.4'),None)
 return x['stages'].get(k)

def meanmetric(v,e,key,profile):
 values=[metric(s(v,e,profile,t),key) for t in (1,2,3)]
 return None if any(x is None for x in values) else sum(values)/3

with (root/'stage-comparison.tsv').open('w') as f:
 f.write('engine\tposition\ttrial\tA_ms\tS_ms\tB_ms\tS_minus_A_ms\tB_minus_A_ms\tB_minus_S_ms\n')
 for e in ('HYPERRAFT','JRAFT'):
  for i,key in enumerate(keys,1):
   for t in (1,2,3):
    a,b,c=[metric(s(v,e,t=t),key) for v in 'ASB']
    differences=[None if x is None or y is None else x-y for x,y in ((b,a),(c,a),(c,b))]
    f.write('\t'.join([e,str(i),str(t)]+[ms(v) for v in [a,b,c]+differences])+'\n')

# Explain mechanisms separately from measured changes. Do not reuse historical
# numeric narratives or label every residual as a thread/GC wait.
notes={
1:(('请求进队列、被取出、创建处理对象、检查请求并分配索引。以前首次创建 Appends 会在请求中加载这个类；现在 Runtime 在组装副本时先初始化它。JRaft 在启动时已创建自己的队列消费者，走的不是这个处理对象。J 的准入还提前结束在日志管理器入口，不能把两列总差额全解释成队列更快。',
     '本轮 S 验证默认初始化，B 验证额外显式类预加载。1.4 降低只说明这段变短；要结合无探针全程判断实际收益。若仍慢，按下图分清 submit、发布、取出和 reserve，继续定位最大的未覆盖调用。',
     '旧 T1 唤醒 / T3 组合 / T6 缩锁是持续负载实验，不是本轮冷首笔结果；不能用它们排除现在的调度成本。预接纳和自主存储消费已存在，本轮没有再次改它们。'),
    ('Requests enter a queue, are extracted, create a work object, pass checks and reserve indexes. Appends previously loaded on its first request; Runtime now initializes it during replica assembly. JRaft creates its own queue consumer at startup and does not use this H work type. J admission also ends earlier at log-manager entry, so the entire gap is not queue superiority.',
     'S tests default initialization; B tests additional explicit class preload. A lower 1.4 is a shorter interval, not automatically a probe-free gain. For remaining cost, separate submit, publication, extraction and reserve, then instrument the largest uncovered call.',
     'Historical T1 wakeup, T3 combination and T6 lock experiments concern sustained load, not these first writes. Pre-admission and autonomous storage consumption already exist and are unchanged.')),
2:(('这是第 9 加第 12 项，表示接纳以后到真正开始业务计算。它没有额外工作，不能再加到全程里。',
     '顺着 9 的发送 / ACK 和 12 的提交文件 / 解码查差额。验收同时看 2 和无探针全程，避免只把成本从一个编号挪到另一个编号。',
     '本轮仅改变初始化时机；没有修改复制协议、提交顺序或 Apply 调度。'),
    ('This is position 9 plus 12, from acceptance until business computation. It is an enclosing span, not extra work.',
     'Trace the gap through send/ACK in 9 and commit file/decoding in 12. Check both position 2 and probe-free E2E so moving costs between labels is not mistaken for a gain.',
     'Only initialization placement changes here; replication, commit order and Apply scheduling are unchanged.')),
3:(('双方使用同一账户计算实现。以前第一次调用才初始化 AccountComputation，因此类加载也记在“计算”里。现在账户状态机在构造时主动初始化计算类型；两边都这样做。这个修复属于账户应用，不代表 Runtime 能自动初始化任意用户业务类。',
     '比较 S/A 看构造时初始化的效果，比较 B/S 看额外类预加载的效果。剩下的 prepare、对象创建和未覆盖方法仍可能触发 lambda、JIT 或调度；Class.forName 不会执行业务方法，也不保证完成 JIT。下一步看方法自身及 CPU，不再笼统称为账户算法慢。',
     '已验证预加载前没有业务请求、prepare/apply 或历史记录；没有用一笔隐藏业务预热。减少业务检查、状态更新或对象语义的方案未实施。'),
    ('Both engines use the same account computation. AccountComputation previously initialized on first invocation, charging loading to computation. Account-state-machine construction now initializes the computation types on both sides. This is application-owned preparation, not automatic Runtime initialization of arbitrary user business classes.',
     'S/A measures constructor preparation; B/S measures additional explicit preload. Remaining prepare, allocations and uncovered calls may still trigger lambdas, JIT or scheduling. Class.forName executes no business method and does not finish JIT. Next inspect method self wall and CPU rather than labeling all cost account-algorithm work.',
     'Qualification verifies no earlier business request, prepare/apply or history. No hidden warmup write was used. Business checks and state semantics were not reduced.')),
4:(('双方把同一计算结果安装到内存账户状态、回执和事件历史，使用相同 SHARED 策略。',
     '只有重复样本都显示这里大，才进一步检查历史更新和对象复制。某次更快不能证明整个引擎内存结构更优；不同副本可能抢先完成共享类初始化。',
     '本轮没有改状态安装或历史策略。保留这些成本，不能把现有 SHARED 再算成新增收益。'),
    ('Both install the same result into in-memory account state, receipts and outbox using SHARED history.',
     'Inspect history updates and copying only if independent samples consistently show excess cost. A single faster sample does not prove engine-wide memory superiority; another replica may initialize shared classes first.',
     'State installation and history strategy are unchanged. Existing SHARED behavior is not a new gain.')),
5:(('账户执行结束后，调用方还要拿到结果。H 的测试适配器轮询完成状态，J 通过状态机回调；两边都含结果编解码。poll 的自身时间累计多次检查，不是一段连续睡眠，也不是所有 H 客户端的共同实现。',
     '若仍是大头，分别做“通知替代轮询”和“结果对象交付 / 编解码”的单变量实验；先保留回执、错误和换 Leader 时的请求归属。',
     '本轮 B 提前加载部分 codec 类型，没有删除编解码、改变回调或轮询。后两项优化 NOT RUN。'),
    ('After account execution, the caller must obtain the result. H\'s adapter polls completion; J uses a state-machine callback. Both include result codecs. Poll self wall accumulates multiple checks, not one sleep or a universal H client design.',
     'If still large, independently compare notification versus polling and direct result delivery versus codecs, preserving receipt/error/leadership ownership.',
     'B preloads some codec types, but removes no codec work and changes neither callback nor polling. Those optimizations are NOT RUN.')),
6:(('从接纳到存储线程开始，包含构造日志任务、登记复制工作、入队与线程交接。存储线程可能在入队函数返回以前已经开始，因此不能把生产者整个入队调用都叫排队。J 这里还包含索引分配和内存登记。',
     '比较实际入队前、发布过程和发布后等待；只优化确认大的那段。方法墙钟包含内部初始化及抢占，不等于纯 CPU。',
     '本轮没改队列容量、线程池、通知方式或存储并发。不能重新用旧版唯一槽机制解释当前所有时间。'),
    ('Acceptance to storage start includes task construction, replication registration, enqueue and handoff. Storage can start before the enqueue call returns; that entire producer call is not queue residence. J also includes index assignment and memory registration here.',
     'Separate preparation before enqueue, publication and waiting after publication. Optimize the measured large part. Method wall time includes initialization and preemption, not just CPU.',
     'Queue capacity, pools, notification and storage concurrency are unchanged. The historical sole-slot explanation cannot account for all current time.')),
7:(('这是 Leader 的日志持久化调用，内部包含日志编码、文件写和 force。force 的方法时间包括 JVM、操作系统和文件系统等待，不能直接叫物理硬盘服务时间。',
     '先对照文件写、force 和元数据替换的实际调用；单条首笔不能验证大批次吞吐。后续合并元数据写或减少复制要单独测，并保留同步落盘保证。',
     'H 文件日志与 J RocksDB 路径不同。此次没有改持久化或 force；变快 / 变慢只能先记作初始化实验中的观测，不能宣布磁盘算法改进。'),
    ('Leader persistence includes encoding, file writes and force. Force wall time includes JVM, OS and filesystem waits; it is not pure device service.',
     'Compare write, force and metadata replacement calls. One first write cannot establish batch throughput. Any coalesced metadata write or reduced copy requires a separate experiment with synchronous durability preserved.',
     'H file logging and J RocksDB differ. Neither persistence nor force changed here; observed movement is not a new disk-algorithm improvement.')),
8:(('首次发送到 ACK 返回，不是纯网络。它包含发送准备、链路传递、Follower 调度、Follower 落盘、回复与 Leader 消费 ACK。H 的关联记录可以跟到应答副本；J 未关联的部分仍标 UNKNOWN，不能用任意 Follower 的落盘代替。',
     '根据图中最大的已关联段决定查通信、磁盘还是消费线程。端到端必须同时下降；只是把 ACK 处理挪到别的线程不算省掉工作。',
     '本轮没有改 Aeron/TCP、复制窗口、批量大小或 ACK 协议；网络图标仅表示该段涉及通信。'),
    ('First send to ACK is not pure network. It includes send preparation, transport, follower scheduling/persistence, reply and leader ACK consumption. H can correlate the responder; uncorrelated J details remain UNKNOWN rather than using an arbitrary follower\'s persistence.',
     'Use the largest correlated segment to choose transport, disk or consumer-thread work. Require E2E improvement; moving ACK handling between threads does not remove work.',
     'Aeron/TCP, replication window, batch size and ACK protocol are unchanged. Network icons identify participation, not pure transit.')),
9:(('这段从接纳日志开始，到决定派发提交结束。顺序是“发送前 → 首次发送到 ACK（第 8 项）→ ACK 后推进提交”。第 8 项已经在里面；本地日志落盘还可能与复制交叠。',
     '发送前变长就找组包、首次类型初始化和可发送条件；ACK 后变长才查完成回执消费和提交推进。不能把整段都说成“等上一轮”。单条测试已排除上一笔业务，但没有排除启动维护和调度。',
     '本轮只改变准备时机，没有放开日志可发送前缀、term 检查或提交规则；这些安全判断不能为了对齐图而删除。'),
    ('Acceptance to commit dispatch consists of before-send, first-send-to-ACK (position 8), then ACK-to-commit progression. Position 8 is already inside 9. Local log persistence may overlap replication.',
     'If before-send grows, inspect assembly, first type initialization and eligibility. Inspect completion consumption/commit progression only when after-ACK grows. Do not call the whole span waiting for a previous round: the test excludes prior business, not startup maintenance or scheduling.',
     'Only preparation timing changes. Send-prefix eligibility, term checks and commit rules remain; safety checks cannot be deleted to match a diagram.')),
10:(('H 决定提交后，要准备一个提交位置持久化任务并交给存储线程。J 没有同一独立提交文件任务，所以这里是 N/A，不是 J 所有提交工作为零。',
      '如果增大，再测任务构造、发布和消费者启动，验证有界合并通知是否有效。',
      '本轮未改这条存储任务路径，未增加专属线程或每 Group 线程池。'),
     ('H prepares and hands off a commit-position persistence task. J lacks the same independent commit-file task; N/A does not mean zero commit work in J.',
      'If it grows, separate construction, publication and consumer start before testing bounded notification coalescing.',
      'This task path is unchanged; no dedicated or per-group pools were added.')),
11:(('H 在多数派确认后把提交位置另写到磁盘。J 当前路径推进内存提交位置并交给状态机，没有对应的独立提交文件写。这是 H 的真实额外串行依赖。',
      '若要减少，应单独评审提交位置能否与其他写合并、崩溃后如何推导恢复边界，再验证成功回执与恢复一致。本轮没有证明可以直接删掉。',
      '持久化格式、force、恢复协议均未改；提交元数据合并 NOT RUN。'),
     ('After quorum, H separately persists the commit position. J advances its in-memory commit position and hands off to the FSM without the corresponding file write. This is a real additional serial dependency in H.',
      'Reducing it requires a separate design for coalesced writes or recovery-derived boundaries, followed by acknowledged-success and crash-recovery checks. This experiment does not prove it can simply be removed.',
      'Persistence format, force and recovery protocol are unchanged. Commit metadata coalescing is NOT RUN.')),
12:(('提交派发后，H 先经过第 10、11 项，再让协议线程确认，最后解码并进入业务计算。J 没有 H 的提交文件，但仍需推进状态机、解码和线程交接。解码已在执行，不能全部叫“等待”。',
      '图中把提交落盘、确认交接、decode/read 分开。优先处理实测的大段；仅唤醒线程不能消除实际解码。B 提前加载 codec 类型不等于事先执行解码。',
      '本轮不改 Apply 顺序或成功语义。提交文件设计、完成通知、减少解码三种方案须独立验证，不能把同时变化归给单一机制。'),
     ('After dispatch, H goes through 10/11, owner acknowledgement, decoding and business computation. J lacks H\'s commit file but still advances its FSM, decodes and hands off. Decoding is execution, not all waiting.',
      'Separate commit persistence, acknowledgement/handoff and decode/read. Prioritize measured large parts; a wakeup cannot eliminate active decoding. B loads codec types without executing decode beforehand.',
      'Apply order and success semantics are unchanged. Commit-file redesign, notification and reduced decoding need independent tests; combined changes cannot be credited to one mechanism.'))}

for lang in ('zh-CN','en'):
 zh=lang=='zh-CN';ix=0 if zh else 1
 def tr(c,e):return c if zh else e
 out=['# '+tr('普通写入：启动初始化与双方预加载对比','Normal writes: default startup preparation and symmetric preload'),'',
  tr('旧报告保留。本报告将原代码冷首笔 A、新代码默认启动 S、双方额外显式预加载 B 放在同一台 Actions 机器上比较；三组都没有业务预热，每次新 JVM、空账户历史，只发一条请求。','Earlier reports remain intact. This report compares old-code cold first write A, candidate default startup S and additional symmetric explicit preload B on one Actions runner. All start fresh JVMs with empty business history and exactly one request; none uses a business warmup.'),'',
  f"[GitHub Actions {d['workflow']['runId']}](https://github.com/smartscity/HyperRaft/actions/runs/{d['workflow']['runId']}) · A `{d['sources']['control']['commit']}` · S/B `{d['sources']['candidate']['commit']}`.",'',
  tr('**实施范围：** Runtime 默认在副本组装时初始化四个写入处理类型；账户应用在状态机构造时初始化计算类型，两引擎相同。B 另外通过有限清单初始化 H 34 / J 30 个类型。初始化阶段没有构造假业务或调用 prepare/apply；未修改持久化或放宽 Raft 安全判断。','**Implementation:** Runtime initializes four write-work types during replica assembly. The account application initializes computation types during state-machine construction for both engines. B additionally initializes a finite catalog of 34 H / 30 J types. Initialization performs no synthetic business work or prepare/apply calls. Persistence and Raft checks are unchanged.'),'',
  '## '+tr('总：先看全程，再看核心资源位置','Overview: E2E first, then core resource positions'),'',
  tr('下面先汇总三次独立首笔的算术平均；它只描述这三个样本，不是稳态平均或性能承诺。P99 / P99.9 / 吞吐容量均为 N/A。','The following arithmetic means summarize the three independent first writes only, not steady-state means or a performance guarantee. P99 / P99.9 / throughput capacity are N/A.'),'',
  '| '+tr('指标','Metric')+' | A ms | S ms | B ms | S − A | B − A |','|---|---:|---:|---:|---:|---:|']
 for label,e,key,profile in [(tr('H 无探针全程','H probe-free E2E'),'HYPERRAFT','e2e','probe-free'),
     (tr('J 无探针全程','J probe-free E2E'),'JRAFT','e2e','probe-free'),
     (tr('H 诊断 1.4','H diagnostic 1.4'),'HYPERRAFT','1.4','diagnostic'),
     (tr('H 诊断 3','H diagnostic 3'),'HYPERRAFT','compute','diagnostic'),
     (tr('J 诊断 3','J diagnostic 3'),'JRAFT','compute','diagnostic')]:
  a,b,c=[meanmetric(v,e,key,profile) for v in 'ASB']
  out.append(f'| {label} | {ms(a)} | {ms(b)} | {ms(c)} | {delta(b,a)} | {delta(c,a)} |')
 out += ['',f'![A/S/B](changes.{lang}.svg)','',
  tr('图固定使用第 1 次；下面列出全部三次，不挑最好的一次。正数表示变慢，负数表示缩短。三次首笔没有资格给 P99、容量或稳态结论。','Figures consistently use trial 1; all three trials follow, without selecting the best. Positive changes are slower; negative changes are shorter. Three first writes do not establish P99, capacity or steady-state behavior.'),'']
 for profile in ('probe-free','diagnostic'):
  out+=['### '+tr('无探针全程' if profile=='probe-free' else '带细分探针全程','Probe-free E2E' if profile=='probe-free' else 'Diagnostic E2E'),'',
    '| Engine | Trial | A ms | S ms | B ms | S − A | B − S |','|---|---:|---:|---:|---:|---:|---:|']
  for e in ('HYPERRAFT','JRAFT'):
   for t in (1,2,3):
    a,b,c=[s(v,e,profile,t)['e2eNanos'] for v in 'ASB']
    out.append(f'| {e} | {t} | {ms(a)} | {ms(b)} | {ms(c)} | {delta(b,a)} | {delta(c,b)} |')
  out+=['']
 out += [tr('无探针和诊断是不同 JVM、不同请求，不能逐段相减算精确探针税。S/A 包含 Runtime 与账户应用启动初始化；B/S 才是额外清单预加载。两边都改了账户构造，不能把差额全归给 Runtime 那四个类型。','Probe-free and diagnostic samples use different JVMs and requests; subtraction cannot yield an exact per-stage observer tax. S/A includes Runtime and application startup preparation; B/S isolates additional catalog preload. Both account constructors changed, so the entire difference cannot be credited to the four Runtime types.'),'',
   '### '+tr('默认启动 S：核心位置','Default startup S: core positions'),'',f'![S overview](S-default/overview.{lang}.svg)','',
   '### '+tr('双方预加载 B：核心位置','Symmetric preload B: core positions'),'',f'![B overview](B-preload/overview.{lang}.svg)','',f'![legend](B-preload/legend.{lang}.svg)','',f'![timeline](B-preload/timeline.{lang}.svg)','',
   tr('图标说明涉及网络、磁盘、内存、线程或 JVM；不表示整段都是该资源服务时间。未知部分仍是 UNKNOWN。全程 = 1 → 9 → 12 → 3 → 4 → 5；2 = 9 + 12；9 包含 8；12 包含 10、11。各资源行可能重叠，不能相加。','Icons identify network, disk, memory, threads or JVM participation, not pure resource service time. Unknown parts remain UNKNOWN. E2E = 1 → 9 → 12 → 3 → 4 → 5; 2 = 9 + 12; 9 includes 8; 12 includes 10/11. Resource rows can overlap and must not be summed.'),'',
   '```mermaid',(root/f'B-preload/flow.{lang}.mmd').read_text().rstrip(),'```','',
   '### '+tr('重点：1.4 与 3 到底变了多少','Focus: measured changes in 1.4 and 3'),'']
 for key in ('1.4','compute'):
  out += [f'#### {"3" if key=="compute" else key}','', '| Engine | Trial | A ms | S ms | B ms | S − A | B − A | B − S |','|---|---:|---:|---:|---:|---:|---:|---:|']
  for e in ('HYPERRAFT','JRAFT'):
   for t in (1,2,3):
    a,b,c=[metric(s(v,e,t=t),key) for v in 'ASB']
    out.append(f'| {e} | {t} | {ms(a)} | {ms(b)} | {ms(c)} | {delta(b,a)} | {delta(c,a)} | {delta(c,b)} |')
  out += ['']
 out += [tr('J 的 1.4 没有独立同边界指标，所以 N/A 不是没有检查或索引工作。类加载移动到启动前的证据、以及仍存在的差距，见[结论与验证](findings.zh-CN.md)。','J has no separately measured same-boundary 1.4; N/A is not absence of checks or indexing. See [findings and validation](findings.en.md) for startup loading evidence and remaining gaps.'),'',
  '### '+tr('代价移到哪里：启动时间单列','Where the cost moves: separate startup timing'),'',
  '| Profile | Engine | Trial | S startup ms | B startup ms | B preload ms |','|---|---|---:|---:|---:|---:|']
 for p in ('probe-free','diagnostic'):
  for e in ('HYPERRAFT','JRAFT'):
   for t in (1,2,3):
    a,b=s('S',e,p,t)['startup'],s('B',e,p,t)['startup']
    out.append(f"| {p} | {e} | {t} | {ms(a['startupNanos'])} | {ms(b['startupNanos'])} | {ms(b['preloadNanos'])} |")
 out += ['',tr('startup 从 Java main 入口到业务就绪，包含建组、选举和 500 ms 稳定观察；不是纯类加载。B preload 包含在 B startup 中，不能再相加。旧二进制没有 startup 起点，所以 A startup 为 N/A；不能声称省掉的首笔时间全部等量搬到了启动。','Startup runs from Java main entry to readiness, including fleet creation, election and 500 ms stability observation; it is not pure loading. B preload is inside B startup, not additive. The old binary has no startup-start marker, so A startup is N/A; request savings cannot be claimed to move one-for-one into startup.'),'',
  f'![startup order](flow.startup.{lang}.svg)','',
  '## '+tr('分：1～12 与子步骤逐项比较','Detail: positions 1–12 and their substeps'),'',
  tr('每项表列诊断第 1 次，A/S/B 都与同组 JRaft 对比。子图列默认 S 和额外预加载 B。自身墙钟扣除已测子调用，仍可能含未测方法、调度、类加载或探针，不能当成纯 CPU。全量三次调用保存在各组 complete-calls.tsv。','Each table compares diagnostic trial 1 against the matching JRaft variant. Substep charts show default S and additional B. Self wall excludes measured child calls but may include uncovered methods, scheduling, loading or probes; it is not pure CPU. Each variant retains all three trials in complete-calls.tsv.'),'']
 for i,key in enumerate(keys,1):
  out += [f'### {i}. {names[i-1][ix]}','', '| Variant | H ms | J ms | H − J |','|---|---:|---:|---:|']
  for v in 'ASB':
   h,j=[metric(s(v,e),key) for e in ('HYPERRAFT','JRAFT')]
   out.append(f'| {v} | {ms(h)} | {ms(j)} | {delta(h,j)} |')
  status=tr('初始化时机的改动已确认；耗时变化见本项 A/S/B，同一实验改变了多种类型，不能独占归因于某一个类。',
            'Initialization placement changed; A/S/B quantify this interval. Multiple types changed together, so no single class receives exclusive causal credit.') if i in (1,3) else tr(
            '下述路径机制可由源码确认；本轮未单独改变该路径，数值变动的独占原因仍是 UNKNOWN。不能把一次涨跌写成算法优劣。',
            'The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.')
  if i==2:status=tr('这是包含关系，不存在独立的“第 2 项原因”；原因须落到 9 与 12。','This is containment; there is no independent position-2 cause. Attribute work through 9 and 12.')
  out += ['', '**'+tr('归因状态。','Attribution status.')+'** '+status,'',
    '**'+tr('在做什么、为什么不同。','Work and mechanism.')+'** '+notes[i][ix][0],'',
    '**'+tr('下一步怎么更优。','Next optimization.')+'** '+notes[i][ix][1],'',
    '**'+tr('本轮已做 / 排除范围。','Tested / ruled-out scope.')+'** '+notes[i][ix][2],'',
    tr('证据：上表对应 `preload-summary.json` 的同组 `stages`；子图对应 `atomic.regions` 与完整调用表。边界保持与[原冷首笔诊断](../2026-11-08-atomic-write/final-report.zh-CN.md)一致。',
       'Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).'),'']
  if i!=2:
   for v in 'SB':out += [f'**{v}**','',f'![{v} {i}]({dirs[v]}/leaves-{i}.{lang}.svg)','']
 out += ['## '+tr('完整数据、复现和边界','Complete data, reproduction and limits'),'',
  tr('同一 hosted 机器、三副本同 JVM；H Aeron / J native TCP；嵌入式客户端不含客户端网络 RPC。窗口 1、批次 32 条 / 48 KiB、SHARED、J sync/syncMeta/pipeline 保持一致。独立 JVM 的类加载、JIT 与操作系统调度仍会波动。','One hosted machine, three replicas in one JVM; H Aeron / J native TCP; embedded client excludes client network RPC. Window 1, batch 32 / 48 KiB, SHARED and J sync/syncMeta/pipeline remain fixed. Fresh JVM loading, JIT and OS scheduling still vary.'),'',
  '- [A '+tr('完整子步骤','complete leaves')+f'](A-cold/leaf-index.{lang}.md)',
  '- [S '+tr('完整子步骤','complete leaves')+f'](S-default/leaf-index.{lang}.md)',
  '- [B '+tr('完整子步骤','complete leaves')+f'](B-preload/leaf-index.{lang}.md)',
  '- [preload-summary.json](preload-summary.json) / [comparison.json](comparison.json)',
  '- ['+tr('源码与证据地图','Source and evidence map')+'](source-map.md)',
  '- ['+tr('全部三次、全部步骤变化','All trials and all stage changes')+'](stage-comparison.tsv)',
  '- [A calls](A-cold/complete-calls.tsv) / [S calls](S-default/complete-calls.tsv) / [B calls](B-preload/complete-calls.tsv)',
  '- ['+tr('结论与实际验证','Findings and actual validation')+f'](findings.{lang}.md)',
  '- ['+tr('上一份冷首笔报告','Previous cold-first-write report')+f'](../2026-11-08-atomic-write/final-report.{lang}.md)','',
  '```bash','python3 -B scripts/benchmark/normal_preload.py validate --output /path/to/artifact/measurement --report /tmp/preload-validated',
  'python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/figures.py docs/benchmark/analysis/2026-11-08-preload',
  'python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/startup_evidence.py docs/benchmark/analysis/2026-11-08-preload /path/to/artifact/measurement',
  'python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/report.py docs/benchmark/analysis/2026-11-08-preload',
  'python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/findings.py docs/benchmark/analysis/2026-11-08-preload','```','']
 old=json.loads((root.parent/'2026-11-08-atomic-write/single-summary.json').read_text())
 out += ['### '+tr('原报告与本轮 A 的关系','Previous report versus this run\'s A control'),'',
  tr('A 使用原报告对应代码重新跑在本轮机器上；原报告数字列在这里留档。跨运行可能换机器或调度状态，不直接相减宣布优化收益；S/A、B/A 使用本轮同机对照。','A reruns the old report\'s code on this run\'s machine. Original observations are retained below. Different runs may change machines or scheduling; do not subtract them to claim gains. S/A and B/A use this run\'s same-host controls.'),'',
  '| Engine | Trial | '+tr('原无探针全程 ms | 原诊断全程 ms | 原 1.4 ms | 原 3 ms','Old probe-free E2E ms | Old diagnostic E2E ms | Old 1.4 ms | Old 3 ms')+' |',
  '|---|---:|---:|---:|---:|---:|']
 for e in ('HYPERRAFT','JRAFT'):
  for t in (1,2,3):
   a=next(x for x in old['samples'] if (x['engine'],x['trial'],x['profile'])==(e,t,'probe-free'))
   b=next(x for x in old['samples'] if (x['engine'],x['trial'],x['profile'])==(e,t,'diagnostic'))
   out.append(f"| {e} | {t} | {ms(a['e2eNanos'])} | {ms(b['e2eNanos'])} | {ms(metric(b,'1.4'))} | {ms(metric(b,'compute'))} |")
 out+=['']
 (root/f'README.{lang}.md').write_text('\n'.join(out))
