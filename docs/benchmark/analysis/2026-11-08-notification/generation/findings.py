"""Present measured changes separately from implementation claims and hypotheses."""
import json,statistics,sys
from pathlib import Path

root=Path(sys.argv[1]);data=json.loads((root/'notification-summary.json').read_text())
def samples(variant,engine,profile='diagnostic'):
 return [s for s in data['samples'] if (s['variant'],s['engine'],s['profile'])==(variant,engine,profile)]
def value(s,key):return s['e2eNanos'] if key=='e2e' else s['stages'][key]
def mean(v,e,k,p='diagnostic'):return statistics.mean(value(s,k) for s in samples(v,e,p))/1e6
P,N='polling-baseline','apply-notification';H,J='HYPERRAFT','JRAFT'
main=[(1,'admission',('准入','Admission')),(9,'commit_ready',('接纳至提交派发','Accepted to commit dispatch')),
      (12,'apply_dispatch',('提交派发至业务 Apply','Commit dispatch to business Apply')),
      (3,'compute',('业务计算','Computation')),(4,'install',('状态安装','Installation')),
      (5,'delivery',('结果交付','Result delivery'))]
children=[('5.1',('编码结果及 Apply 收尾','Result encoding and Apply return')),
          ('5.2',('发布进度与通知前的收尾','Progress publication before notice')),
          ('5.3',('发通知、唤醒并交接给结果线程','Notify, wake and hand off to result worker')),
          ('5.4',('消费通知并判断能否成功','Consume notice and validate success')),
          ('5.5',('取结果、释放收条和开始派发','Take bytes, release receipt and begin dispatch')),
          ('5.6',('派发、解码和完成调用方 Future','Deliver, decode and complete caller Future'))]
hp,hn,jp,jn=[mean(v,e,'e2e','probe-free') for v,e in ((P,H),(N,H),(P,J),(N,J))]
hp5,hn5,jp5,jn5=[mean(v,e,'delivery') for v,e in ((P,H),(N,H),(P,J),(N,J))]
def region(s,rid):return next(r for r in s['atomic']['regions'] if r['id']==rid)
def child_mean(rid):return statistics.mean(region(s,rid)['durationNanos'] for s in samples(N,H))/1e6
def loading(s,rid,name):
 r=region(s,rid)
 return max([min(e['end'],r['end'])-max(e['begin'],r['begin']) for e in s['atomic']['jvmOverlaps']
             if e['type']=='jdk.ClassLoad' and e['thread']==r['thread'] and e.get('loadedClass')==name
             and e['begin']<r['end'] and e['end']>r['begin']]+[0])/1e6
focus=[]
for s in samples(N,H):
 r=region(s,'5.5');call=max([c for c in r['completeCalls'] if c['method'].endswith('PendingWrites.finish')],key=lambda c:c['inclusiveNanos'])
 focus.append(dict(trial=s['trial'],admissionIngressMs=region(s,'1.1')['durationNanos']/1e6,
  notificationClassLoadOverlapMs=loading(s,'1.1','io.hyperraft.runtime.state.ApplyResultNotification'),
  finishWallMs=call['inclusiveNanos']/1e6,finishCpuMs=call['cpuNanos']/1e6,
  dispatchSwitchClassLoadOverlapMs=loading(s,'5.6','io.hyperraft.server.write.WriteCompletionTracker$1')))
(root/'focus-evidence.json').write_text(json.dumps(focus,indent=2)+'\n')
for lang in ('zh-CN','en'):
 zh=lang=='zh-CN'
 def tr(c,e):return c if zh else e
 def change(a,b):return f'{b-a:+.3f} ms / {(b/a-1)*100:+.2f}%'
 headline=tr(
  f'**改成主动通知后的实测结果：H 无探针全程 {hp:.3f} → {hn:.3f} ms（{change(hp,hn)}）；诊断第 5 项 {hp5:.3f} → {hn5:.3f} ms（{change(hp5,hn5)}）。** 新版 J 无探针全程 {jn:.3f} ms，H 仍比 J 多 {hn-jn:.3f} ms，约 {hn/jn:.2f} 倍。',
  f'**Measured after active notification: H probe-free E2E {hp:.3f} → {hn:.3f} ms ({change(hp,hn)}); diagnostic position 5 {hp5:.3f} → {hn5:.3f} ms ({change(hp5,hn5)}).** N J probe-free E2E is {jn:.3f} ms; H remains {hn-jn:.3f} ms higher, or {hn/jn:.2f} times J.')
 out=['# '+tr('结果交付改造：收益、代价与下一步','Result notification: observed gains, costs and next steps'),'',headline,'',
  tr('这些是三个独立冷首笔的均值，不能证明稳态吞吐或 P99。P 和 N 的 JRaft 算法完全相同，J 的全程仍从 ',
     'These are means of three independent cold first writes, not steady-state throughput or P99 evidence. The JRaft algorithm is identical in P and N, yet its E2E changes from ')+f'{jp:.3f} → {jn:.3f} ms'+tr('，说明运行批次本身存在波动；不能把 H 每一项变化都算成通知收益。','; run-to-run variation exists, so not every H stage change is a notification effect.'),'',
  tr('H 三次无探针结果并非都改善：第 1 次 35.367 → 52.980 ms，后两次 56.729 → 31.536、67.002 → 40.099 ms。均值下降是事实，“每次都更快”尚未成立。',
     'H does not improve in all three probe-free trials: trial 1 is 35.367 → 52.980 ms, followed by 56.729 → 31.536 and 67.002 → 40.099 ms. The mean decreases; consistently faster completion is not established.'),'',
  tr(f'**为什么无探针全程改善，诊断第 1、5 项却变慢？** 它们来自不同 JVM 的请求，而且新增的生产收条/通知方法增加了诊断覆盖。H 诊断全程本身是 {mean(P,H,"e2e"):.3f} → {mean(N,H,"e2e"):.3f} ms，与无探针趋势相反。现有数据不能把无探针少掉的 {hp-hn:.3f} ms 精确分到某个步骤，也不能证明全由去轮询贡献。诊断样本用于定位，不能拿它的阶段变化拆另一个无探针请求。',
     f'**Why does probe-free E2E improve while diagnostic positions 1/5 regress?** These are requests in different JVMs, and the added receipt/notification methods expand diagnostic coverage. H diagnostic E2E itself is {mean(P,H,"e2e"):.3f} → {mean(N,H,"e2e"):.3f} ms, opposite to the probe-free direction. The {hp-hn:.3f} ms probe-free reduction cannot be assigned precisely to a stage or exclusively to polling removal. Diagnostic localization does not decompose a different probe-free request.'),'',
  '## '+tr('1. 确实改掉了什么','1. What the implementation actually removes'),'',
  tr('以前需要调用方反复查看 commitIndex / appliedIndex，看到完成后才取回执。现在 Apply 先编码结果并发布 appliedIndex，再发一个通知；结果线程收到后核对原任期、期限和持久化结果，交付业务响应。生产 RPC 和 Benchmark 共用这条路径。追加失败、换任期、Apply 失败和关闭也会唤醒等待者；超时由最近截止时间唤醒，不扫描所有请求的提交进度。',
     'P repeatedly inspected commitIndex/appliedIndex before retrieving the receipt. N encodes the result, publishes appliedIndex and signals the result worker, which validates the original term, deadline and persistence outcome before delivering the business response. Production RPC and Benchmark share this path. Append failure, term changes, Apply failure and shutdown also signal waiters; the nearest deadline wakes timeout handling without scanning commit progress.'),'',
  tr('这不是删除一个 poll 调用就没有代价：Benchmark 现在走真实生产收条，增加入口登记；H 还保留一次到结果线程的交接，防止调用方回调卡住 State。J 示例通常在状态机回调链里直接完成业务 Future，且早于 native appliedIndex 对外发布。这是两个适配器的交付边界区别，不是 J 没返回结果。',
     'Removing polling is not free: Benchmark now registers a real production receipt, adding ingress work. H also retains a result-worker handoff so caller continuations cannot block State. The J adapter normally completes its business Future inline on the FSM callback chain, before native appliedIndex publication. This is an adapter delivery-boundary difference, not an omitted J result.'),'',
  f'![delivery](flow.delivery.{lang}.svg)','',
  '## '+tr('2. 第 5 项现在花在哪儿','2. Where position 5 now spends time'),'',
  '| '+tr('新版 H 子步骤 | 三次均值 ms | 最小～最大 ms','N H child | Three-trial mean ms | Minimum–maximum ms')+' |','|---|---:|---:|']
 for rid,label in children:
  vals=[next(r['durationNanos'] for r in s['atomic']['regions'] if r['id']==rid)/1e6 for s in samples(N,H)]
  out.append(f'| {rid} {label[not zh]} | {statistics.mean(vals):.3f} | {min(vals):.3f}–{max(vals):.3f} |')
 out += [f'| '+tr('合计（与第 5 项相等）','Sum (exactly position 5)')+f' | {hn5:.3f} | — |','',
  tr(f'J 的第 5 项均值为 {jn5:.3f} ms，包含安装后返回、编码、回调、解码；H 多 {hn5-jn5:.3f} ms。J 没有与 H 六段一一对应的探针边界，不能把 J 总时间填成六个零。',
     f'J position 5 averages {jn5:.3f} ms, including post-install return, encoding, callback and decoding; H is {hn5-jn5:.3f} ms higher. J lacks one-to-one probe boundaries for H’s six children; its work must not be represented as six zeros.'),'',
  tr('5.3 包含生产者发通知及线程交接；只有更细的唤醒/调度证据才能区分“还在发通知”和“已唤醒但未运行”。方法 self 墙钟也可能包含类加载、抢占和探针成本，不等于纯 CPU。具体调用和同线程类加载标记见第 5 项子图，未覆盖区间保留 UNKNOWN。',
     '5.3 includes producer notification and worker handoff. Finer wakeup/scheduling evidence is needed to separate notification execution from runnable-but-not-running delay. Method self wall includes potential loading, preemption and instrumentation; it is not pure CPU. Position-5 child figures show calls and aligned class loads; uncovered time remains UNKNOWN.'),'',
  tr(f'**本轮最慢的是通知后的收尾和交付。** 5.5 + 5.6 平均 {child_mean("5.5")+child_mean("5.6"):.3f} ms，占第 5 项 {(child_mean("5.5")+child_mean("5.6"))/hn5*100:.1f}%；发通知和线程交接 5.3 仅占 {child_mean("5.3")/hn5*100:.1f}%。因此下一步优先查收条清理和结果派发。继续只调唤醒频率，处理不到本轮最大的时间块。',
     f'**Post-notice cleanup and delivery dominate this measurement.** 5.5 + 5.6 average {child_mean("5.5")+child_mean("5.6"):.3f} ms, {(child_mean("5.5")+child_mean("5.6"))/hn5*100:.1f}% of position 5; notification/handoff 5.3 is {child_mean("5.3")/hn5*100:.1f}%. Prioritize receipt cleanup and delivery. Wakeup tuning alone cannot address the largest measured block.'),'',
  '| '+tr('试次 | 1.1 入口 ms | 同期通知类加载 ms | finish 墙钟 / CPU ms | 同期交付状态分派类加载 ms',
                       'Trial | 1.1 ingress ms | Overlapping notification class load ms | finish wall / CPU ms | Overlapping status-dispatch class load ms')+' |',
  '|---:|---:|---:|---:|---:|']
 for e in focus:
  out.append(f'| {e["trial"]} | {e["admissionIngressMs"]:.3f} | {e["notificationClassLoadOverlapMs"]:.3f} | {e["finishWallMs"]:.3f} / {e["finishCpuMs"]:.3f} | {e["dispatchSwitchClassLoadOverlapMs"]:.3f} |')
 out += ['',tr('**第 1 项为什么变长：** 新 Benchmark 第一次经过生产收条和通知对象的建立。1.1 平均 '+f'{child_mean("1.1"):.3f} ms，'+'三个样本均记录到 ApplyResultNotification 在请求内首次加载。它解释了部分入口工作发生在哪里；类加载事件可能包含诊断字节码转换和调度，不能把表中时间都当成生产环境可节省的纯类加载成本。',
     f'**Why measured admission grows:** the new Benchmark first enters production receipt/notification construction. 1.1 averages {child_mean("1.1"):.3f} ms, and all three samples record ApplyResultNotification loading during the request. This locates part of ingress work; class-load wall may include diagnostic transformation and scheduling, so it is not a pure production saving estimate.'),'',
  tr('**第 5 项为什么仍慢：** 已把 5.5 的主要时间定位到 PendingWrites.finish（删除截止时间记录、关闭收条、归还额度、记录指标、创建交付任务）。第 2 次这一调用花 5.721 ms，线程 CPU 只有 1.074 ms；剩余墙钟的具体原因仍是 UNKNOWN，不能直接叫抢锁或 GC。5.6 三次都遇到状态分派辅助类 WriteCompletionTracker$1 的首次加载，其中第 2 次重叠 3.053 ms。这些都发生在业务 Apply 已结束以后。',
     '**Why delivery remains slow:** most of 5.5 is located inside PendingWrites.finish: deadline removal, receipt closure, credit return, metrics and delivery-task creation. In trial 2 it takes 5.721 ms wall but 1.074 ms thread CPU; the remaining wall cause is UNKNOWN, not established lock contention or GC. All three 5.6 samples encounter first loading of status-dispatch helper WriteCompletionTracker$1, overlapping 3.053 ms in trial 2. This work occurs after business Apply has finished.'),'',
  tr('**下一步的顺序：** ① 把 finish 内的五件事分别标时，同时保留完整调用 CPU，先查明 5.5；② 将通知类型和状态分派的必要初始化放到各自组件启动阶段，用无业务预写的证据验证，再保留无探针对照；③ 根据拆分结果减少重复构造或指标开销。已测的 WriteApplication.bytes 取出/复制调用在三次 5.5 中仅约 0.003～0.004 ms，不是这个区间的主要慢点；这不排除其他边界的复制。5.3 也不是当前首要目标。上述后续改法均 NOT RUN，不能把预估节省写成实测收益。',
     '**Next order:** (1) time the five finish responsibilities separately, retaining complete-call CPU; (2) initialize required notification/status-dispatch types within their owning startup lifecycles, prove there are no business warmup writes, and retain probe-free controls; (3) reduce redundant construction or metric work only where the split supports it. The observed WriteApplication.bytes retrieval/copy call takes only about 0.003–0.004 ms in each 5.5 sample and does not dominate this interval; copies at other boundaries are not ruled out. 5.3 is also lower priority. These next changes are NOT RUN, not measured savings.'),'',
  '## '+tr('3. 哪些位置变短，哪些变长','3. Which positions decrease or increase'),'',
  tr('只列互不重叠的主线，用同一诊断样本的阶段划分；这些数值不用于拆解另一个无探针 JVM 的全程。',
     'Only non-overlapping main-path positions are listed, using diagnostic measurements. They do not decompose E2E from a separate probe-free JVM.'),'',
  '| '+tr('位置','Position')+' | H P ms | H N ms | H N − P ms | J N ms | H N − J N ms |','|---|---:|---:|---:|---:|---:|']
 for number,key,label in main:
  a,b,c=[mean(v,e,key) for v,e in ((P,H),(N,H),(N,J))]
  out.append(f'| {number}. {label[not zh]} | {a:.3f} | {b:.3f} | {b-a:+.3f} | {c:.3f} | {b-c:+.3f} |')
 out += ['',tr('本轮直接改动第 1、5 项的工作。第 9、12 项的复制、提交文件持久化和 Apply 前调度没有更改；数值有变化，也不能直接认领为算法收益。',
     'This change directly alters work in positions 1 and 5. Replication, commit-file persistence and pre-Apply scheduling in 9/12 are unchanged; numerical movement is not proof of an algorithmic gain.'),'',
  '## '+tr('4. 已验证与未排除','4. Established and unresolved'),'',
  tr('已验证：真实业务结果、提交与 Apply 成功边界、原任期校验、结果先发布后订阅、追加失败、Apply 失败、超时、关闭、额度归还和回调隔离。通过阻塞编码证明额度满时拒绝，通过阻塞调用方回调证明 State 仍能继续 Apply。',
     'Verified: real business results, commit/Apply success boundaries, original-term validation, publication before subscription, append/Apply failures, timeout, shutdown, credit return and callback isolation. Held encoding proves full-window rejection; a blocked caller continuation proves State still advances Apply.'),'',
  tr('未排除：冷首笔类加载和调度波动；探针覆盖增加对诊断值的影响；不同 J/H 入口与 appliedIndex 发布边界。未尝试：把用户回调放回 State、提前返回成功、取消提交持久化、无界增加在途量。它们不能作为本次结果的解释或已验证方案。',
     'Unresolved: cold loading/scheduling variation, extra diagnostic-probe overhead, and J/H ingress/appliedIndex publication differences. Not tried: user continuations on State, early success, dropping commit persistence or unbounded inflight. None is an established explanation or validated optimization.'),'',
  f'- [{tr("十二步骤及完整子图","Twelve positions and complete child diagrams")}](README.{lang}.md)',
  '- [Verification](verification.md) / [Source boundaries](source-map.md) / [Focused call evidence](focus-evidence.json)','']
 (root/f'findings.{lang}.md').write_text('\n'.join(out))
 p=root/f'README.{lang}.md';body=p.read_text();marker='## '+tr('总：全程与核心资源位置','Overview: E2E and core resource positions')
 body=body.replace(marker,headline+'\n\n['+tr('收益、代价与下一步','Gains, costs and next steps')+f'](findings.{lang}.md)\n\n'+marker,1)
 admission=tr(f'**本轮定位：** 第 1 项从 {mean(P,H,"admission"):.3f} 增至 {mean(N,H,"admission"):.3f} ms；其中 1.1 入口平均 {child_mean("1.1"):.3f} ms。新加入的生产收条/通知路径首次使用及同期类加载是已定位的额外工作，不能再把整个差额称为队列等待。',
  f'**Measured localization:** position 1 rises from {mean(P,H,"admission"):.3f} to {mean(N,H,"admission"):.3f} ms; ingress 1.1 averages {child_mean("1.1"):.3f} ms. First use and aligned loading in the added production receipt/notification path are located extra work, not all queue residence.')
 delivery=tr(f'**本轮定位：** 第 5 项平均退步 {hn5-hp5:.3f} ms。5.5 收条清理/派发准备 + 5.6 交付/解码占 {(child_mean("5.5")+child_mean("5.6"))/hn5*100:.1f}%；5.3 通知交接平均只有 {child_mean("5.3"):.3f} ms。先拆 finish 内的清理和指标工作，再验证首次加载移到启动阶段；本轮没有证明结果复制或唤醒是主要慢点。',
  f'**Measured localization:** position 5 regresses by {hn5-hp5:.3f} ms on average. Cleanup/preparation 5.5 plus delivery/decode 5.6 accounts for {(child_mean("5.5")+child_mean("5.6"))/hn5*100:.1f}%; notice handoff 5.3 averages only {child_mean("5.3"):.3f} ms. Split finish cleanup/metrics first, then validate startup initialization; this run does not identify byte copying or wakeup as the dominant cost.')
 for phrase,paragraph in [(tr('**慢在哪里、为什么。** 请求要先编码','**Work and cause.** The request is encoded'),admission),
                          (tr('**慢在哪里、为什么。** 旧版本','**Work and cause.** P waited'),delivery)]:
  body=body.replace(phrase,paragraph+'\n\n'+phrase,1)
 p.write_text(body)
