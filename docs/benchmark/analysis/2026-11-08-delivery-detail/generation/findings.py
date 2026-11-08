"""Plain-language measured conclusions; preserves unresolved internal causes."""
import json,sys
from pathlib import Path
from common import *
root=Path(sys.argv[1]);d=json.loads((root/'delivery-summary.json').read_text())
def regionmean(v,id):return avg([focus(s,id)['durationNanos'] for s in samples(d,v,'HYPERRAFT')])
def methods(v,id,engine='HYPERRAFT'):
 rows=samples(d,v,engine);allkeys=set()
 for s in rows:
  region=next(r for r in s['atomic']['regions'] if r['id']==id);allkeys.update(region['selfByMethod'])
 return sorted([(k,avg([next(r for r in s['atomic']['regions'] if r['id']==id)['selfByMethod'].get(k,0) for s in rows])) for k in allkeys],key=lambda x:-x[1])
labels={
'FixedAccountDriver.lambda$drive$3':('测试驱动器记录完成时间、创建终态对象','driver timestamp capture and terminal object creation'),
'WriteReceipt.lambda$delivery$1':('交付任务调用回调的剩余代码','remaining delivery-task callback work'),
'WriteCompletionTracker.lambda$submit$2':('服务端 Future 传递的剩余代码','remaining server Future propagation'),
'HyperRaftNormalLane.lambda$submit$0':('结果适配器回调的剩余代码','remaining result-adapter callback work'),
'WriteCompletionTracker.result':('写入状态转指标类别','write-status to metric-category mapping'),
'ClientObservation.completed':('记录结果指标','terminal metrics recording'),
'AccountCodec.decodeResult':('结果解码入口的剩余代码','remaining result decoder entry'),
'AccountCodec.lambda$decodeResult$5':('结果解码内部回调','internal result-decoder callback'),
'AccountCodec.decode':('字节解码的剩余代码','remaining byte decoder work'),
'AccountCodec.readResult':('读取结果字段','read result fields'),
'WriteCompletionTracker.deliver':('外层结果派发的剩余代码','remaining outer result dispatch'),
'UNOBSERVED':('尚未覆盖的代码或探针间隙','unobserved code or probe gaps')}
for lang in ('zh-CN','en'):
 zh=lang=='zh-CN';ix=not zh
 def tr(a,b):return a if zh else b
 def m(v,e,k,p='diagnostic'):return mean(d,v,e,k,p)
 def fmt(k):return labels.get('.'.join(k.split('.')[-2:]),(k,k))[ix] if k!='UNOBSERVED' else labels[k][ix]
 out=['# '+tr('这次到底慢在哪、改了什么、还剩什么','What was slow, what changed, and what remains'),'']
 out += [tr('**先看真实全程：** H 无探针三次均值 D → S 为 ','**Probe-free E2E first:** H three-trial mean D → S is ')+f"{ms(m('D','HYPERRAFT','e2e','probe-free'))} → {ms(m('S','HYPERRAFT','e2e','probe-free'))} ms ({gap(m('S','HYPERRAFT','e2e','probe-free'),m('D','HYPERRAFT','e2e','probe-free'))}). "+tr('同组 S 的 JRaft 为 ','JRaft S in the same matrix is ')+ms(m('S','JRAFT','e2e','probe-free'))+' ms.','',
 tr('对照解释：S 相对 D 的 H 全程变化，必须同时看 J 的变化。J 代码未改却也会随冷启动和运行环境波动；三次样本不能把 H 的全部差额独占归给初始化。P 是同轮旧版控制，不能改拿上次不同机器运行的数值当本轮基线。','Control interpretation: assess H S-versus-D E2E alongside the J control. Unchanged J code still varies with cold startup and runner conditions. Three samples cannot exclusively attribute all H movement to initialization. P is the same-run old-revision control; do not substitute another run as baseline.'),'',
 tr('**第 1 项：旧图把一大段未观测的内部调用压成了“admit”。** 本轮直接框住结果预留；它需要占用额度、创建结果及通知对象、加入登记表。D → S 的结果预留均值是 ','**Position 1: the old graph compressed unobserved internals into “admit”.** Result reservation now has its own boundary: acquire credit, construct result/notification, register. Reservation D → S mean is ')+f"{ms(opmean(d,'D','1.1','WRITE_RESULT_RESERVE'))} → {ms(opmean(d,'S','1.1','WRITE_RESULT_RESERVE'))} ms. "+tr('1.1 总区间为 ','The complete 1.1 region is ')+f"{ms(regionmean('D','1.1'))} → {ms(regionmean('S','1.1'))} ms.",'',
 tr('源码上的改动很小：组装结果登记表时先初始化通知类型和状态枚举。新的请求仍在原位置占额度、绑定日志，不是假写一笔来预热。S 的三个独立 JVM 均验证这些类型在 ready 前加载；实际初始化位置同时由构造调用链确认。','The source change is narrow: initialize notification and state enum types when assembling the result ledger. Actual requests still reserve credit and bind logs at their original points; no fake warmup write is issued. All three S JVMs confirm named types loaded before ready, with initialization placement confirmed by the construction call chain.'),'',
 tr('**5.5：把“收条清理”拆开后，不能再把整段当成删除记录慢。** 以下是同探针 D → S 的三次均值：','**5.5: receipt retirement is no longer one opaque bucket.** These are three-trial means with the same D/S probe plan:'),'',
 '| '+tr('实际工作','Actual work')+' | D ms | S ms | S − D |','|---|---:|---:|---:|']
 for key in list(OPS)[1:-1]:
  a,b=[opmean(d,v,'5.5',key) for v in ('D','S')];out.append(f'| {OPS[key][ix]} | {ms(a)} | {ms(b)} | {gap(b,a)} |')
 a,b=[opmean(d,v,'5.5','WRITE_RETIRE_CLIENT_METRIC') for v in ('D','S')]
 out += ['',tr('“更新客户端在途计数”原来第一次才创建递减函数。现在将同一个函数在指标类初始化时绑定；计数仍通过 AtomicLong 更新，仍不低于零。它从 ','“Update client inflight metric” previously linked its decrement function on first use. The same function is now bound during metric-class initialization, retaining AtomicLong updates and the zero floor. Its measured operation changes from ')+f'{ms(a)} → {ms(b)} ms. '+tr('这不是减少了一次必要清理，也不是把额度提前归还。','No required cleanup is removed and credits are not returned earlier.'),'',
 tr('**5.6：分别看到分类、指标、Future 回调、解码和测试驱动器。** 三次均值如下；每项是扣除已观测子调用后的自身墙钟，仍含未观测内部代码。','**5.6: classification, metrics, Future callbacks, decoding and the driver are separated.** Means below are self wall time after observed children are removed; unobserved internals remain.'),'',
 '| '+tr('具体方法中的工作','Work inside the method')+' | D ms | S ms |','|---|---:|---:|']
 dm,sm=dict(methods('D','5.6')),dict(methods('S','5.6'))
 for key in sorted(set(dm)|set(sm),key=lambda k:-max(dm.get(k,0),sm.get(k,0))):out.append(f'| {fmt(key)} (`{key.split(".")[-1]}`) | {ms(dm.get(key,0))} | {ms(sm.get(key,0))} |')
 out += ['',tr('结果分类仍调用原来的 switch；构造 WriteCompletionTracker 时先执行一次纯分类，以便生成的映射表在启动阶段准备好。它不发送结果，也不改成功条件。JDK Future 内部的每一次 CAS/分配没有逐条插桩，不能把回调自身时间宣称为“纯 Future 开销”。','The status classifier retains its original switch. Construction calls the pure mapping once to prepare its generated table at startup. It sends no result and changes no success condition. Individual JDK Future CAS/allocation operations are not instrumented; callback self time is not “pure Future cost”.'),'']
 out += [tr('**不能把 5.6 的大幅下降全部归功于初始化。** D 第 1 次的 5.6 是 20.414 ms，其中记录到 14.141 ms 全 JVM GC 暂停，完整落在结果适配器回调自身区间内。那一段线程主要是被暂停，并不是 Future 执行了 14 ms。D 另外两次 5.6 仅 1.311 / 4.013 ms，S 三次是 2.225 / 2.548 / 2.570 ms。S 没录到同类暂停，不证明初始化改动消除了 GC。分类表初始化的收益与这个尖峰必须分开看。','**Do not attribute the entire 5.6 decrease to initialization.** D trial 1 spent 20.414 ms in 5.6, including a recorded 14.141 ms JVM-wide GC pause entirely inside adapter callback self time. The thread was paused; this was not 14 ms of Future execution. D trials 2/3 are 1.311 / 4.013 ms; S trials are 2.225 / 2.548 / 2.570 ms. No corresponding pause was recorded in S; this does not establish that initialization eliminated GC. Classifier preparation and this spike are separate findings.'),'',f'![GC pause](jvm-pauses.{lang}.svg)','',f'[{tr("暂停与代码的精确交集，包含全部 18 次诊断检查","Exact pause/code intersections, including all 18 diagnostic checks")}](jvm-pauses.{lang}.md)','']
 top=methods('S','5.6')[0]
 out += [tr('S 的 5.6 中，当前最大的已观测自身区间是：','The largest currently observed S self bucket in 5.6 is: ')+f'**{fmt(top[0])} — {ms(top[1])} ms**. '+tr('它对应具体方法边界，不等于已经证明了内部每一微秒的原因。','This identifies a method boundary, not the internal cause of every microsecond.'),'',
 tr('**JRaft 为什么不同。** 本轮 JRaft 适配器也编码并返回真实业务结果，但用状态机任务的回调链，没有 H 的本地结果登记表及独立结果线程。S 第 5 项 H/J 为 ','**Why JRaft differs.** The J adapter in this Benchmark also encodes and returns business results, through its FSM task callback chain rather than H’s local result ledger and separate result worker. S position 5 H/J means are ')+f"{ms(m('S','HYPERRAFT','delivery'))} / {ms(m('S','JRAFT','delivery'))} ms. "+tr('因此可以比较第 5 项共同总边界，不能虚构一个 J 的“清理收条 0 ms”。','Compare this common position-5 boundary; do not invent a J “zero-ms receipt retirement” measurement.'),'',
 '## '+tr('下一步，按测到的工作改','Next steps tied to measured work'),'',
 '1. '+tr('对 5.6 的测试驱动器终态对象做双方一致的启动准备试验。它属于 Benchmark 记账，不属于 Raft 复制；先看同线程 `FixedAccountDriver$Terminal` 类加载，再验证双方无探针全程。此方案 NOT RUN，不把它算成本轮已兑现收益。','Test symmetric startup preparation for the driver terminal object. This is Benchmark bookkeeping, not Raft replication. Correlate same-thread `FixedAccountDriver$Terminal` loading, then compare both probe-free engines. NOT RUN; no claimed gain.'),
 '2. '+tr('若 5.5 创建交付任务仍占主要时间，单独比较目前捕获式 lambda 与明确的不可变交付任务，检查首次连接、对象分配和回调耗时。保持清理后派发及 State 线程隔离；此方案 NOT RUN。','If delivery-task construction dominates 5.5, independently compare the capturing lambda with an explicit immutable delivery task, separating first linkage, allocation and callback work. Preserve retire-before-dispatch and State isolation. NOT RUN.'),
 '3. '+tr('对剩余 1.1 的收条构造和工厂调用继续关联分配/类加载，不再泛称为“队列等待”。只有 1.3 的数据支持时才改队列调度；先保持索引、任期、失败和额度所有权。','Correlate remaining 1.1 receipt/factory work with allocation/loading instead of calling it queue wait. Change queue scheduling only when 1.3 supports it; preserve index, term, failure and credit ownership.'),
 '4. '+tr('先保留本轮初始化改动与证据，再用独立、授权的更多冷启动及持续负载验证波动和长尾。三次首笔不足以声称 P99 改善或吞吐提升；本轮未运行这些后续试验。','Retain the initialization change and evidence, then use separately authorized cold-start repetitions and sustained load to assess variability and tails. Three first writes do not establish P99 or throughput gains; those follow-ups were not run.'),'',
 f'[{tr("完整报告和十二项对比","Full twelve-position report")}](README.{lang}.md) · [{tr("所有细分边界与 JVM 证据","All focused boundaries and JVM evidence")}](detail.{lang}.md).','']
 (root/f'findings.{lang}.md').write_text('\n'.join(out)+'\n')
