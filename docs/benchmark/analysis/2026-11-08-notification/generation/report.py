"""Evidence-bound bilingual twelve-position notification report."""
import json,sys
from pathlib import Path
root=Path(sys.argv[1]).resolve();d=json.loads((root/'notification-summary.json').read_text())
variants={'polling-baseline':'P','apply-notification':'N'}
keys=['admission','consensus_apply','compute','install','delivery','storage_queue','storage_io','replication','commit_ready','commit_queue','commit_io','apply_dispatch']
names=[('准入等待','Admission'),('接纳至业务 Apply','Accepted to business Apply'),('业务计算','Business computation'),('状态安装','State installation'),('结果交付','Result delivery'),('日志任务准备与排队','Log preparation and queue'),('Leader 日志持久化','Leader log persistence'),('首次发送至 ACK','First send to ACK'),('接纳至提交派发','Accepted to commit dispatch'),('提交任务准备与排队','Commit preparation and queue'),('提交位置持久化','Commit position persistence'),('提交派发至业务 Apply','Commit dispatch to business Apply')]
def sample(v,e,p='diagnostic',t=1):
 return next(x for x in d['samples'] if (variants[x['variant']],x['engine'],x['profile'],x['trial'])==(v,e,p,t))
def metric(x,k):return x['e2eNanos'] if k=='e2e' else x['stages'].get(k)
def mean(v,e,k,p='diagnostic'):
 a=[metric(sample(v,e,p,t),k) for t in (1,2,3)]
 return None if any(x is None for x in a) else sum(a)/3
def ms(v):return 'N/A' if v is None else f'{v/1e6:.3f}'
def delta(a,b):return 'N/A' if a is None or b is None else f'{(a-b)/1e6:+.3f} ms / {(a/b-1)*100:+.2f}%'
notes=[
(('请求要先编码、建立生产结果收条，再进入协议队列并分配索引。本轮新版本增加了真实生产收条、截止时间登记和通知订阅；旧 Benchmark 直接 append，随后从账户快照拿结果。两者业务结果相同，但入口工作量确实改变了。JRaft 经 Disruptor 交给日志管理器，第 1 项在那里就结束，索引等工作还会落在后续编号。',
  '先看 1.1 的生产入口工作，再看 1.3 队列交接和 1.4 接纳处理。只有关联类加载或具体完整调用，才能把差额分到初始化、分配或等待。可以减少收条构造和重复字节复制；必须保留先占额度、后绑定日志的顺序。',
  '本轮用真实生产结果链替换旧适配器；不把第 1 项的变化都归给队列。上一轮默认初始化与双方预加载已测，旧 T1/T3/T6 是不同的持续负载实验，不能直接排除本轮冷首笔调度成本。'),
 ('The request is encoded, registered with a production result receipt, then admitted by the protocol queue. N adds real production receipt, deadline and notification registration; P called append directly and later retrieved the account receipt. Business results match, but ingress work changed. J admission ends earlier at log-manager entry, before some index/cache work.',
  'Inspect 1.1 production ingress before 1.3 handoff and 1.4 admission. Attribute loading, allocation or waiting only with correlated events or complete calls. Reduce receipt construction or duplicate byte copies while preserving reservation before log binding.',
  'This experiment replaces the old adapter with the production completion path. Earlier startup/preload and sustained-load T1/T3/T6 experiments do not isolate this first-write queue cost.')),
(('这里是第 9 加第 12 项：接纳后，复制、提交、落盘确认、状态机调度和解码都可能还没结束。它本身没有另一份开销。',
  '把差额落回 9.1/9.2/9.3 和 12 的子步骤，不能再把第 2 项加进全程。',
  '通知改动发生在结果交付，并未取消接纳到 Apply 的安全依赖。本项数值变化不能单凭本轮证明是提交算法改善。'),
 ('This is positions 9 plus 12: replication, commit, persistence acknowledgement, FSM dispatch and decoding before business computation. It is not an extra cost.',
  'Assign the difference to 9.1/9.2/9.3 and position 12 children; never add position 2 to E2E again.',
  'Result notification does not remove pre-Apply safety dependencies. Movement here alone does not establish an improved commit algorithm.')),
(('双方执行同一个账户计算代码。这里是账户变更计算，不包括等待多数派。首次执行仍可能受到类加载和 JIT 影响；同一业务代码不保证同样的冷启动时间。',
  '按 prepare 及其子调用和同期 JVM 事件看差额；若是未覆盖区间，继续补探针。不要为了降低这一项提前返回业务成功。',
  '上一轮初始化/预加载实验保留；本轮没有修改账户计算算法。结果编码没有算入这个业务计算边界。'),
 ('Both engines execute the same account computation. This is business change calculation, not quorum waiting. First execution can still differ through class loading and JIT.',
  'Use prepare descendants and aligned JVM events; instrument uncovered residue instead of assuming GC. Do not acknowledge before successful business Apply.',
  'Earlier startup/preload experiments remain separate. The computation algorithm is unchanged; result encoding is outside this computation boundary.')),
(('这里把计算出的账户余额、回执和事件装进新状态。双方采用相同共享历史策略。它包含内存分配和状态安装，不能称为磁盘写入。',
  '检查安装及历史记录子调用；减少对象复制须保持状态快照不可变、回执身份与重复请求行为。',
  '本轮未改安装算法或历史保留策略。三个冷样本的波动不能独占归因于通知。'),
 ('This installs balances, receipts and events in the new account state. Both use the same shared history policy. These are allocations and state installation, not disk writes.',
  'Inspect installation/history descendants. Reducing copies must preserve immutable snapshots, receipt identity and duplicate-request behavior.',
  'Installation and history policy are unchanged; three cold samples cannot attribute their movement exclusively to notification.')),
(('旧版本：Apply 做完后，调用方下一次检查进度才取到账户回执，再编码、解码。新版本：Apply 内编码结果，发布进度后主动发通知，结果线程检查原任期、期限和成功条件，再派发给调用方解码。JRaft 也在状态机路径编码，通过任务回调链直接交付结果，因此它同样返回业务结果。H 另外交给独立结果线程，保留一次交接，以免调用方回调阻塞后续 Apply。',
  '本轮已经去掉成功路径上的提交/Apply 轮询；剩下的是编码、进度发布、跨线程交接、成功判断、复制结果字节与解码。5.3 是通知发布到消费开始，包含生产者通知和唤醒，不能全叫操作系统等待；5.4 再单列成功判断。下一步只优化最大的实测子段，例如减少多次字节复制、在启动时初始化收条类型；不能把客户端回调塞回 State 线程来省交接。',
  '已实施并验证：主动通知、通知先到/订阅后到、超时和换任期收尾、回调隔离。旧第 5 项并不全是轮询成本；新旧编码位置和入口也不同。因此第 5 项下降不等于全程必然下降。'),
 ('P waited for the caller to observe commit/Apply, then looked up, encoded and decoded the account receipt. N encodes during Apply, publishes progress, notifies the result worker, validates the original term/deadline/success boundary, and dispatches bytes for decoding. JRaft also encodes on its FSM path and directly delivers through its task callback chain. H adds a separate result worker, retaining a handoff so caller continuations cannot block subsequent Apply.',
  'Commit/Apply polling is removed from the success path. Encoding, publication, cross-thread handoff, validation, byte copies and decoding remain. 5.3 includes producer notification and wakeup until consumption, not all OS wait; 5.4 separately measures the success decision. Optimize the largest measured child, such as redundant copies or first-use receipt classes. Do not run client continuations on State just to remove a handoff.',
  'Implemented and checked: active notification, publication/subscription races, timeout/term termination and callback isolation. Old position 5 was not pure polling cost; encoding placement and ingress also differ. A position-5 gain need not improve E2E.')),
(('接纳日志后还要构造存储任务，交给存储线程。这里既有实际构造工作，也有线程接手前的等待。JRaft 使用自己的日志管理器和磁盘队列。',
  '把 submit、入队、实际 I/O 开始对应起来；只有队列驻留大才优先改唤醒或调度。不能把存储任务构建的类加载算成磁盘慢。',
  '自主存储消费和预接纳是既有实现；本轮没有再次改动。直接放开顺序或无界积压未尝试，也不作为建议。'),
 ('Accepted logs still require storage-task construction and transfer to a storage worker. This includes active work and waiting for pickup. JRaft uses its own log manager and disk queue.',
  'Correlate submission, enqueue and actual I/O start. Change wakeups/scheduling only if residence dominates; task-construction class loading is not disk service time.',
  'Autonomous storage consumption and pre-admission already exist and are unchanged. Unbounded inflight or dropped ordering is not a candidate.')),
(('H 写日志段并执行持久化操作；J 经 RocksDB 同步写入。文件组织和 native 内部工作不同。墙钟包括调用包装、类加载和操作系统执行，不能全部当成磁盘设备服务时间。',
  '查看 write、force、文件替换子调用。进一步改动须核对 fsync 次数、写入字节和故障恢复，保留已确认成功的持久性。',
  '本轮没有改文件格式、force 或 RocksDB sync。这里的差额不是已验证的通知收益。'),
 ('H writes log segments and durability operations; J performs synchronous RocksDB writes. File organization and native work differ. Wall time includes wrappers, loading and OS execution, not just device service.',
  'Inspect write, force and replacement calls; future changes need fsync/byte counts and failure recovery while preserving acknowledged durability.',
  'File format, force and RocksDB sync are unchanged; differences here are not established notification gains.')),
(('首次发送后要到达 Follower、排队、落盘、回 ACK，再被 Leader 消费。图中的网络往返包含 Follower 磁盘，不能当成纯网络延迟。H 的获胜 ACK 对端已关联；J 的细粒度对端关联仍未测到。',
  'H 根据五个子步骤定位；J 未关联的部分保留 UNKNOWN，下一步先补 receive/落盘/ACK 同一 RPC 身份，不能凭总体差额猜网络更快。',
  '窗口 1、每批 32 条/48 KiB 对齐；双方底层传输仍是 Aeron 与 JRaft 原生 TCP。本轮没有更换网络或复制协议。'),
 ('The request reaches a follower, queues, persists, returns an ACK and is consumed by the leader. RTT includes follower disk, not pure network. H identifies the winning ACK peer; the equivalent fine-grained J peer correlation remains unmeasured.',
  'Use H’s five children; keep missing J internals UNKNOWN. Add same-RPC receive/persistence/ACK identity before assigning a network advantage.',
  'Window 1 and batch 32 entries/48 KiB are aligned. Transports remain Aeron versus native JRaft TCP; neither transport nor replication protocol changes here.')),
(('先准备并发送日志，再等 ACK，最后派发提交：9.1、9.2、9.3 正好拆开这三段。第 8 项就是其中的 9.2。JRaft 也要复制和确认多数派，不能把它的提交回调当成没有这条依赖。',
  '若 9.1 最大，就追到构造任务、复制准备与实际发送；若 9.2 最大，转第 8 项；若 9.3 最大，检查 ACK 消费和提交派发。不要再笼统说“在等上一轮”。',
  '本轮每个 JVM 只发一笔，业务历史为空，启动持久化已结束，所以没有上一笔业务请求的积压。本轮未改第 9 项算法，变化只能作为现象，不能认领为通知机制的直接收益。'),
 ('9.1 prepares/sends logs, 9.2 waits for ACK, and 9.3 dispatches commit. Position 8 is exactly 9.2. JRaft also replicates and confirms quorum; its callback does not remove that dependency.',
  'If 9.1 dominates, follow task construction, replication preparation and send. If 9.2 dominates, inspect position 8; if 9.3 dominates, inspect ACK consumption and commit dispatch. Do not generically blame a previous round.',
  'Each JVM sends one request with empty business history and settled startup persistence. There is no preceding business backlog. The position-9 algorithm is unchanged, so movement is not a demonstrated direct notification gain.')),
(('H 派发提交后，构造提交位置存储任务并等待存储线程开始。J 没有对应的独立提交文件任务，本项 N/A 不等于 J 所有提交调度成本为零。',
  '区分任务构造和队列等待。若考虑合并提交文件写入，必须另验提交前缀、失败与崩溃恢复，不能只删等待条件。',
  '本轮保持 COMMIT_ONLY 基础与原提交持久化顺序；提交合并 NOT RUN。'),
 ('H constructs a commit-position storage task and waits for storage pickup. J has no corresponding independent commit-file task; N/A does not mean all J commit scheduling is free.',
  'Separate task construction from queue residence. Commit-file coalescing requires independent prefix, failure and crash-recovery validation.',
  'COMMIT_ONLY behavior and commit persistence ordering are preserved; coalescing is NOT RUN.')),
(('多数派确认以后，H 仍要单独持久化提交位置，J 的当前路径没有这次独立文件写。这是源码确认的额外串行工作，具体设备耗时仍应看 force 子调用。',
  '可以评审合并提交元数据或恢复时重建边界，但先回答崩溃后怎样保住已回成功的请求和有序 Apply，不能直接删除落盘。',
  '本轮未改变提交文件和恢复协议；删除/合并提交文件 NOT RUN。'),
 ('After quorum, H separately persists its commit position; the current J path has no equivalent file write. This is source-confirmed extra serial work; use force children for more precise calls.',
  'Review metadata coalescing or recovery-derived boundaries only with a design preserving acknowledged writes and ordered Apply after crashes.',
  'Commit files and recovery are unchanged; removal/coalescing is NOT RUN.')),
(('H 在第 10、11 项完成后，还要确认存储完成、调度 State 线程、读日志和解码，才开始业务计算。J 没有 H 的独立提交文件，但也有状态机派发和解码。',
  '先比较持久化完成到确认、确认到业务计算的子段；正在解码的时间不是排队。按完整调用和同线程 JVM 事件定位，剩余部分继续标 UNKNOWN。',
  '本轮只改变 Apply 后的结果交付，没有更改 Apply 前的提交边界。上一轮解码类型预加载有独立报告，不能把两个实验的收益相加。'),
 ('After 10/11, H acknowledges persistence, schedules State, reads and decodes the log before business computation. J lacks H’s commit file but still dispatches its FSM and decodes.',
  'Compare persistence-to-acknowledgement and acknowledgement-to-computation children. Decoding is not queue wait; use complete calls and same-thread JVM evidence, retaining UNKNOWN residue.',
  'This change affects post-Apply delivery, not the pre-Apply commit boundary. Earlier decoder-class preload has a separate report; experiment gains are not additive.'))]

with (root/'stage-comparison.tsv').open('w') as f:
 f.write('position\tengine\ttrial\tP_ms\tN_ms\tN_minus_P_ms\n')
 for i,k in enumerate(keys,1):
  for e in ('HYPERRAFT','JRAFT'):
   for t in (1,2,3):
    a,b=[metric(sample(v,e,t=t),k) for v in 'PN'];f.write('\t'.join([str(i),e,str(t),ms(a),ms(b),ms(None if a is None or b is None else b-a)])+'\n')
for lang in ('zh-CN','en'):
 zh=lang=='zh-CN';ix=not zh
 def tr(a,b):return a if zh else b
 out=['# '+tr('普通写入：Apply 主动通知与 JRaft 对比','Normal writes: Apply notification versus JRaft'),'',
 f"[GitHub Actions {d['workflow']['runId']}](https://github.com/smartscity/HyperRaft/actions/runs/{d['workflow']['runId']}) · P `{d['sources']['control']['commit']}` · N `{d['sources']['candidate']['commit']}`.",'',
 tr('P 为本轮重跑的旧轮询版，N 为主动通知版。两版本都用默认启动；每个引擎、版本、探针配置各有三次独立首笔。旧报告原样保留。','P is the polling revision rerun in this experiment; N uses active notification. Both use default startup, with three independent first writes per engine/revision/probe profile. Historical reports remain intact.'),'',
 '## '+tr('总：全程与核心资源位置','Overview: E2E and core resource positions'),'',
 '| '+tr('指标','Metric')+' | P ms | N ms | N − P |','|---|---:|---:|---:|']
 for e,k,p,label in [('HYPERRAFT','e2e','probe-free','H '+tr('无探针全程','probe-free E2E')),('JRAFT','e2e','probe-free','J '+tr('无探针全程','probe-free E2E')),('HYPERRAFT','delivery','diagnostic','H '+tr('诊断第 5 项','diagnostic position 5')),('JRAFT','delivery','diagnostic','J '+tr('诊断第 5 项','diagnostic position 5'))]:
  a,b=mean('P',e,k,p),mean('N',e,k,p);out.append(f'| {label} | {ms(a)} | {ms(b)} | {delta(b,a)} |')
 out += ['',tr('以上是三个冷首笔的均值，P99/P99.9/吞吐容量均为 N/A。所有请求都返回实际业务结果，成功要求提交并 Apply。','These are means of three cold first writes; P99/P99.9/capacity are N/A. Every request returns an actual business result after commit and Apply.'),'',
  tr('**本轮结论：** 提交/Apply 轮询已从 H 普通写入结果交付中移除。无探针全程变化为 ','**Conclusion:** H normal-write result delivery no longer polls commit/Apply. Probe-free E2E changes by ')+delta(mean('N','HYPERRAFT','e2e','probe-free'),mean('P','HYPERRAFT','e2e','probe-free'))+tr('；第 5 项变化为 ','; position 5 changes by ')+delta(mean('N','HYPERRAFT','delivery'),mean('P','HYPERRAFT','delivery'))+tr('。两项必须分别判断，不把诊断收益伪装成真实全程收益。','. Assess these separately; diagnostic gains are not probe-free E2E gains.'),'',
  f'![comparison](comparison.{lang}.svg)','',f'![resources](N-notification/overview.{lang}.svg)','',f'![legend](N-notification/legend.{lang}.svg)','',f'![timeline](N-notification/timeline.{lang}.svg)','',
  tr('顺序主线：1 → 9 → 12 → 3 → 4 → 5。2 = 9 + 12；9 包含 8，12 包含 10、11。资源图包含重叠区间，不能相加。网络图标包含 Follower 持久化；线程图标也可能包含执行代码。UNKNOWN 不代表 GC。','Sequential path: 1 → 9 → 12 → 3 → 4 → 5. 2 = 9 + 12; 9 includes 8, and 12 includes 10/11. Resource spans overlap and are not additive. Network spans include follower persistence; thread spans can include executing code. UNKNOWN is not GC.'),'',
  '### '+tr('第 5 项：依赖怎样改变','Position 5: what changed'),'',f'![delivery](flow.delivery.{lang}.svg)','',
  tr('编码从旧 Benchmark 的调用方移到生产 Apply 路径，但仍在第 5 项内。N 的 5.1 到 5.6 与 P/J 的子编号不是一一对应边界；只比较相同的第 5 项总边界。','Encoding moves from the old Benchmark caller into production Apply but remains within position 5. N children 5.1–5.6 are not one-to-one boundary matches for P/J child IDs; compare the common position-5 total.'),'',
  '| '+tr('独立试次','Independent trial')+' | H P '+tr('无探针 ms','probe-free ms')+' | H N ms | J P ms | J N ms |','|---:|---:|---:|---:|---:|']
 for t in (1,2,3):out.append('| '+str(t)+' | '+' | '.join(ms(sample(v,e,'probe-free',t)['e2eNanos']) for e in ('HYPERRAFT','JRAFT') for v in 'PN')+' |')
 out += ['',tr('环境：GitHub hosted、三副本同 JVM、1 Group、1 在途、每批 32 条/48 KiB、复制窗口 1、SHARED 历史、1 GiB 堆。H Aeron、J 原生 TCP。无业务预热、无额外显式类预加载。主 Benchmark 是嵌入式入口，不包含客户端 RPC 网络；生产 RPC 另由真实 Aeron 集成测试验证。','Environment: GitHub hosted, three replicas in one JVM, one Group/inflight, batches 32 entries/48 KiB, replication window 1, SHARED history, 1 GiB heap. H uses Aeron; J native TCP. No business warmup or additional explicit class preload. The main Benchmark uses embedded ingress, excluding client RPC network; real Aeron integration tests separately verify production RPC.'),'',
  tr('探针版与无探针版是不同 JVM 的请求，不能相减得出精确探针税。新增方法探针主要覆盖 H 的结果路径；因此本轮探针全程不是稳定性能排名。','Diagnostic and probe-free samples are separate JVM requests; subtraction is not an exact observer tax. Added probes mainly cover H result delivery, so diagnostic E2E is not a stable performance ranking.'),'']
 for i,(k,name,note) in enumerate(zip(keys,names,notes),1):
  hp,jp,hn,jn=[mean(v,e,k) for v,e in [('P','HYPERRAFT'),('P','JRAFT'),('N','HYPERRAFT'),('N','JRAFT')]]
  out += [f'## {i}. {name[ix]}','', '| H P ms | J P ms | H N ms | J N ms | H N − J N | H N − H P |','|---:|---:|---:|---:|---:|---:|',f'| {ms(hp)} | {ms(jp)} | {ms(hn)} | {ms(jn)} | {delta(hn,jn)} | {delta(hn,hp)} |','']
  if i!=2:out += [f'![{i}](N-notification/leaves-{i}.{lang}.svg)','']
  for engine in ('HYPERRAFT','JRAFT'):
   measured=sample('N',engine)['atomic']['regions']
   selected=[r for r in measured if r['id'].startswith(str(i)+'.') and r['additiveToParent']]
   if selected:
    largest=max(selected,key=lambda r:r['durationNanos'])
    leaves=sorted(largest['selfByMethod'].items(),key=lambda x:-x[1])[:3]
    detail='; '.join(('未覆盖' if zh and m=='UNOBSERVED' else m.split('.')[-2]+'.'+m.split('.')[-1] if m!='UNOBSERVED' else 'UNOBSERVED')+': '+ms(v)+' ms' for m,v in leaves)
    out += [tr('**第 1 次样本定位：** ','**Trial-1 localization:** ')+engine+' '+largest['id']+' = '+ms(largest['durationNanos'])+' ms; '+detail+'.','']
  out += ['**'+tr('慢在哪里、为什么。','Work and cause.')+'** '+note[ix][0],'', '**'+tr('下一步怎样改、怎样验。','Next change and validation.')+'** '+note[ix][1],'','**'+tr('已尝试与排除范围。','Tried and ruled-out scope.')+'** '+note[ix][2],'',
          tr('**证据状态：** 工作机制已按源码核对；跨引擎差额的独占归因仍是部分确认/UNKNOWN。上表是三次均值，下图/子图固定展示第 1 次，所有试次原始调用保留在完整表。','**Evidence status:** mechanisms are source-checked; exclusive attribution of the cross-engine gap remains partial/UNKNOWN. Tables show three-trial means; figures consistently illustrate trial 1. Complete calls preserve every trial.'),'']
 out += ['## '+tr('证据与复现','Evidence and reproduction'),'',
  '- [notification-summary.json](notification-summary.json) / [stage-comparison.tsv](stage-comparison.tsv)',
  f'- [N {tr("完整子步骤","complete leaves")}](N-notification/leaf-index.{lang}.md) / [P](P-polling/leaf-index.{lang}.md)',
  '- [N calls](N-notification/complete-calls.tsv) / [P calls](P-polling/complete-calls.tsv)',
  '- [Verification](verification.md) / [Source map](source-map.md) / [Reproduction](generation/README.md)',
  f'- [{tr("旧预加载报告","Previous preload report")}](../2026-11-08-preload/README.{lang}.md)','']
 (root/f'README.{lang}.md').write_text('\n'.join(out))
