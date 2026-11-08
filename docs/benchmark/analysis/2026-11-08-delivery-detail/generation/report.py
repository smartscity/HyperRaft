"""Bilingual overview, twelve positions and explicit timing containment."""
import csv,html,json,sys
from pathlib import Path
from common import *
root=Path(sys.argv[1]);d=json.loads((root/'delivery-summary.json').read_text());notes=json.loads((Path(__file__).parent/'notes.json').read_text());q=json.loads((root/'qualification.json').read_text())
with (root/'stage-comparison.tsv').open('w') as f:
 w=csv.writer(f,delimiter='\t');w.writerow(['position','profile','revision','engine','trial','ms'])
 for k,profile in [('e2e','probe-free')]+[(k,'diagnostic') for k in KEYS]:
  for v in V:
   for e in ('HYPERRAFT','JRAFT'):
    for s in samples(d,v,e,profile):w.writerow([KEYS.index(k)+1 if k in KEYS else k,profile,v,e,s['trial'],ms(s['e2eNanos'] if k=='e2e' else s['stages'].get(k))])
for lang in ('zh-CN','en'):
 zh=lang=='zh-CN';ix=not zh
 def tr(a,b):return a if zh else b
 def m(v,e,k,p='diagnostic'):return mean(d,v,e,k,p)
 out=['# '+tr('普通写入：收条清理、结果派发与启动初始化','Normal write: receipt retirement, result dispatch and startup initialization'),'','## '+tr('总：全程与核心资源位置','Overview: E2E and core resource positions'),'',
 f"[{tr('原始计时','Original measurement')} {d['workflow']['runId']}](https://github.com/smartscity/HyperRaft/actions/runs/{d['workflow']['runId']}) · "+' · '.join(f"{v} `{d['sources'][k]['commit']}`" for v,k in [('P','previous'),('D','detail'),('S','candidate')])+'.','',
 tr('报告日期：2026-11-09（Asia/Singapore）；目录沿用本次任务启动日期。','Report date: 2026-11-09 (Asia/Singapore); the directory retains the task start date.'),'',
 f"[{tr('修正后校验通过','Corrected qualification PASS')} {q['qualificationRun']}](https://github.com/smartscity/HyperRaft/actions/runs/{q['qualificationRun']})",'',
 tr('原始运行的全量构建和 36 次请求已完成；旧汇总规则因缺少 JDK 类加载事件而失败（该类型可能在录制前已加载）。新的校验只复算原始产物，没有重跑计时或替换样本。','The original full build and all 36 requests completed; the old reducer rejected a missing JDK class-load event (the type may load before recording). The corrected workflow reprocesses the same artifact without timed retries or sample replacement.'),'',
 tr('P = 旧主动通知版本轮重跑；D = 只补细分探针；S = 同样探针，加启动初始化。旧报告原样保留。下面的当前代码指已测 S；最终文档提交的生产/构建/测量代码一致性见验证记录。','P = previous notification revision rerun here; D = finer observation only; S = identical observation plus startup initialization. Historical reports are unchanged. Current code below means measured S; verification records production/build/harness identity at the final report commit.'),'',
 '| '+tr('三次均值','Three-trial mean')+' | P ms | D ms | S ms | S − D | S − P |','|---|---:|---:|---:|---:|---:|']
 for e,k,p,label in [('HYPERRAFT','e2e','probe-free','H '+tr('无探针全程','probe-free E2E')),('JRAFT','e2e','probe-free','J '+tr('无探针全程','probe-free E2E')),('HYPERRAFT','admission','diagnostic','H 1'),('HYPERRAFT','delivery','diagnostic','H 5'),('JRAFT','delivery','diagnostic','J 5')]:
  a,b,c=[m(v,e,k,p) for v in V];out.append(f'| {label} | {ms(a)} | {ms(b)} | {ms(c)} | {gap(c,b)} | {gap(c,a)} |')
 out += ['',tr('这是 36 个独立 JVM 首笔请求：3 版本 × 2 引擎 × 有/无探针 × 3 次。每次只有一笔业务写入，不存在上一笔业务积压；无业务预热、无额外显式 preload。P99/P99.9、吞吐容量、正式 SLA 均为 N/A。','These are 36 independent-JVM first writes: 3 revisions × 2 engines × diagnostic/probe-free × 3 trials. One business write per JVM means no preceding business backlog; no business warmup or optional preload. P99/P99.9, capacity and formal SLA are N/A.'),'',
 tr('JRaft 的生产算法未变。D/S 的 J 控制可以显示冷启动与运行环境波动；P/D 的探针覆盖不同。两次独立 JVM 的差额不是精确探针开销。','JRaft production algorithms are unchanged. D/S J controls expose cold-start and runner variation; P/D have different probe coverage. Differences between independent JVMs are not exact observer overhead.'),'',
 tr('**改进是否有效，要看两件事：** 类型是否确实在 ready 前初始化，以及无探针全程是否改善。诊断子步骤变小本身不能证明实际全程提速；三次样本也不能证明稳定长尾。','**Two separate checks matter:** whether the named types initialize before ready, and whether probe-free E2E improves. A smaller diagnostic child alone does not establish E2E improvement; three samples do not establish stable tails.'),'',
 tr('**JVM 尖峰已单独定位：** D 第 1 次结果派发包含 14.141 ms GC 暂停；P 第 1 次状态安装包含 22.064 ms GC 暂停。它们已经包含在相应步骤内，不能另加，也不能把这些尖峰在 S 中没有出现都算作初始化优化收益。详见 [暂停证据](jvm-pauses.zh-CN.md)。','**JVM spikes located:** D trial 1 result delivery contains a 14.141 ms GC pause; P trial 1 installation contains a 22.064 ms GC pause. These are already inside their stages, not extra costs. Their absence in S cannot all be credited to initialization. See [pause evidence](jvm-pauses.en.md).'),'',
 f'![comparison](comparison.{lang}.svg)','',f'![resources](S-startup/overview.{lang}.svg)','',f'![legend](S-startup/legend.{lang}.svg)','',f'![timeline](S-startup/timeline.{lang}.svg)','',
 tr('网络图标 = 发送至 ACK 的混合路径，包含 Follower 落盘；磁盘图标 = 持久化调用的墙钟，不是独占设备服务时间；内存/线程/CPU 图标说明正在执行的工作，不能把 JVM 停顿或未观测时间擅自分给它。','Network = the mixed send-to-ACK path including follower persistence. Disk = persistence call wall time, not exclusive device service. Memory/thread/CPU icons describe work; JVM stalls and unobserved time are not silently assigned to them.'),'',
 '| '+tr('无探针独立试次','Independent probe-free trial')+' | H P | H D | H S | J P | J D | J S |','|---:|---:|---:|---:|---:|---:|---:|']
 for t in range(3):out.append('| '+str(t+1)+' | '+' | '.join(ms(samples(d,v,e,'probe-free')[t]['e2eNanos']) for e in ('HYPERRAFT','JRAFT') for v in V)+' |')
 out += ['', '| '+tr('无探针启动耗时（三次均值）','Probe-free startup time (three-trial mean)')+' | P ms | D ms | S ms | S − D |','|---|---:|---:|---:|---:|']
 for engine in ('HYPERRAFT','JRAFT'):
  vals=[avg([x['startup']['startupNanos'] for x in samples(d,v,engine,'probe-free')]) for v in V]
  out.append('| '+engine+' | '+' | '.join(ms(x) for x in vals)+' | '+gap(vals[2],vals[1])+' |')
 out += ['',tr('启动统计包含选主和稳定检查，不是这几个初始化函数的独占时间；不能用两个均值相减推算纯初始化成本。','Startup includes election and stability checks, not just these initialization functions; differences of means are not exclusive initialization cost.')]
 out += ['',tr('环境：GitHub hosted、3 副本同 JVM、1 Group、1 在途、复制窗口 1、批次上限 32 条/48 KiB、SHARED 历史、1 GiB 堆。H 使用 Aeron，J 使用 JRaft 1.4.1 原生 TCP。双方都返回账户业务结果，成功均要求提交并 Apply。主测量使用嵌入式入口，不计客户端 RPC 网络；生产 RPC 由真实 Aeron 集成测试覆盖。','Environment: GitHub hosted, 3 replicas in one JVM, 1 Group/inflight, replication window 1, batch limits of 32 entries/48 KiB, SHARED history, 1 GiB heap. H uses Aeron, J JRaft 1.4.1 native TCP. Both return business results after commit and Apply. Embedded ingress excludes client RPC network; real Aeron integration tests cover production RPC.'),'',
 f'[{tr("本轮归因结论与下一步","Measured findings and next steps")}](findings.{lang}.md)','',
 tr('比较边界：H 经过生产收条、期限和结果指标链；J 经过原生 Task 与本轮账户适配器回调。两者在这次稳定任期首笔测试中都提交并 Apply 后返回结果，但包装工作量、线程隔离和失败处理并非完全相同，不能把全程差额都称为 Raft 算法差距。','Comparison boundary: H uses production receipts, deadlines and terminal metrics; J uses a native Task and this account adapter callback. Both return after commit and Apply in the stable-term first-write test, but wrapper work, callback isolation and failure handling are not identical. E2E differences are not entirely Raft algorithm differences.'),'',
 '## '+tr('先回答：这些时间是否原子，是否包含后面？','Are these timings atomic, and do they include later steps?'),'',
 '| '+tr('视图','View')+' | '+tr('包含关系','Containment')+' | '+tr('能否相加','Additive?')+' |','|---|---|---|',
 '| 1 → 9 → 12 → 3 → 4 → 5 | '+tr('同一请求的顺序主线','Sequential path of one request')+' | '+tr('可以，精确闭合全程','Yes, exactly closes E2E')+' |',
 '| 2 | 9 + 12 | '+tr('不能再加一次','Do not add again')+' |',
 '| 9 | 9.1 + 9.2 + 9.3; 8 = 9.2 | '+tr('选父项或子项','Choose parent or children')+' |',
 '| 12 | 10 + 11 + 12.3 + 12.4 (H) | '+tr('选父项或子项；J 无独立 10/11','Choose parent or children; J has no independent 10/11')+' |',
 '| 5 | 5.1 + 5.2 + 5.3 + 5.4 + 5.5 + 5.6 (H) | '+tr('互斥，不能父子重复加','Exclusive children; never count parent twice')+' |',
 '| '+tr('方法自身时间','Method self')+' | '+tr('父区间内，减去已经观测的同线程子调用；还含未观测内部工作','Clipped to parent, observed same-thread children subtracted; unobserved internals remain')+' | '+tr('只在同一方法分区内可加','Only within the same method partition')+' |',
 '| '+tr('完整调用 / JVM 覆盖','Complete calls / JVM overlays')+' | '+tr('含内部调用 / 与方法时间重叠','Includes descendants / overlaps method time')+' | '+tr('不加到方法分区或操作表','Never add to method or operation partitions')+' |','',
 tr('**没有一个数字被宣称是 CPU 指令级的原子耗时。** 最细一层表示当前观测到的方法或操作区间，仍可能包含类加载、锁、JIT 或调度。没有打点的内部工作明确标 UNKNOWN，不再用一个具体名称掩盖它。','**No number is claimed to be CPU-instruction atomic.** The finest level is an observed operation/method interval, which may contain class loading, locks, JIT or scheduling. Unobserved internals remain UNKNOWN rather than receiving an invented specific cause.'),'',
 '### '+tr('旧 1.1.1 的 12.747 ms 到底是什么','What was the old 1.1.1 12.747 ms?'),'',
 tr('旧报告 N 第 1 次样本：1.1 总计 19.606 ms，其中 `PendingWrites.admit` 在 1.1 内的“自身时间”是 12.747 ms。旧探针没有进入工厂里的结果预留过程，所以把那部分也算在 admit 名下。1.1.1 只是按耗时排序的叶子编号，不是固定业务步骤。','Previous report, N trial 1: region 1.1 totaled 19.606 ms; `PendingWrites.admit` self clipped to 1.1 was 12.747 ms. The old probe did not enter result reservation inside the factory, so that work remained attributed to admit. 1.1.1 was a size-ranked leaf, not a stable business step.'),'',
 '```java','// PendingWrites.admit — unchanged admission order','if (!credits.tryAcquire()) { /* reject */ }','receipt = factory.get(); // GroupWrites.receipt -> apply.reserveWrite(...)','// Inside reserveWrite: credit -> new WriteApplication -> new ApplyResultNotification','// Then append reaches SERVER_SUBMIT: region 1.1 ENDS HERE.','// The following admit work runs later, outside the old clipped 1.1.1 bucket:','deadlines.add(receipt);','observation.admitted();','clientObservation.inflightAccepted(Operation.WRITE);','receipt.subscribe(ready, wake);','wake.run();','```','',
 tr('上面是保留顺序的摘录，省略异常分支；[完整源码](../../../../hyperraft-server/src/main/java/io/hyperraft/server/write/PendingWrites.java)。那 12.747 ms 内观测到同线程 `ApplyResultNotification` 类加载约 9.271 ms。它证明该区间确实发生了首次类型准备，不能证明剩余都是它，也不能把它称为 9.271 ms 的纯磁盘加载：加载事件还可能覆盖探针转换和调度。旧 1.1.1 不包含后面的 1.2、1.3 或第 5 项。','This order-preserving excerpt omits failure branches; [full source](../../../../hyperraft-server/src/main/java/io/hyperraft/server/write/PendingWrites.java). A same-thread `ApplyResultNotification` class-load event overlapped about 9.271 ms of that 12.747 ms. This establishes first-use type preparation in the region, not exclusive causation of the remainder or pure disk loading: transformation and scheduling may be inside loading. The old clipped 1.1.1 does not include 1.2, 1.3 or position 5.'),'',
 f'![operations](operations.{lang}.svg)','',f'![delivery](flow.delivery.{lang}.svg)','',f'[{tr("1.1 / 5.5 / 5.6 每次试验的完整拆分、CPU 和 JVM 覆盖","Every trial: focused partitions, CPU and JVM overlays")}](detail.{lang}.md) · [exact segment TSV](focused-segments.tsv).','']
 for i,(key,name,note) in enumerate(zip(KEYS,NAMES,notes),1):
  h,j=m('S','HYPERRAFT',key),m('S','JRAFT',key);hd=m('D','HYPERRAFT',key)
  out += [f'## {i}. {name[ix]}','', '| H P ms | H D ms | H S ms | J S ms | H S − J S | H S − H D |','|---:|---:|---:|---:|---:|---:|', f"| {ms(m('P','HYPERRAFT',key))} | {ms(hd)} | {ms(h)} | {ms(j)} | {gap(h,j)} | {gap(h,hd)} |",'',tr('三次诊断均值；P99/P99.9=N/A。','Three diagnostic means; P99/P99.9=N/A.'),'']
  if i!=2:out += [f'![{i}](S-startup/leaves-{i}.{lang}.svg)','']
  for title,para in zip([tr('正在做什么，为什么有差距','Work and difference'),tr('下一步怎么改、怎么验证','Next change and validation'),tr('已尝试与排除范围','Tried and ruled-out scope')],note[ix]):out += [f'**{title}。** {para}','']
  out += [tr('**证据状态：** 路径机制由源码确认；单个跨引擎差额的独占原因仍是部分确认/UNKNOWN。图固定展示第 1 次，不能拿图的单次数字当三次均值。所有子步骤均保留；细分边界不同的 H/J 项不硬凑一对一。','**Evidence status:** source confirms the mechanism; exclusive attribution of individual cross-engine gaps remains partial/UNKNOWN. Figures consistently show trial 1, not three-trial means. All children are retained; different H/J child boundaries are not forced into equivalence.'),'']
 out += ['## '+tr('实验记录与复现','Experiment ledger and reproduction'),'','| '+tr('改动','Change')+' | '+tr('结论边界','Decision scope')+' |','|---|---|',
 '| P → D | '+tr('新增测量；不作为性能优化，不从两次独立 JVM 相减得到精确探针税。','Adds observation, not an optimization; independent JVM differences are not an exact probe tax.')+' |',
 '| D → S | '+tr('只移动首次初始化。实际收益/退步见总表与逐步骤表；保留原语义。','Moves first-use initialization only. Gains/regressions are in overview and per-position tables; semantics retained.')+' |',
 '| '+tr('无界在途 / 删除持久化 / State 上跑用户回调','Unbounded inflight / removing persistence / user callbacks on State')+' | '+tr('未尝试，不作为降低数字的方法。','Not attempted, not a way to lower measurements.')+' |','',
 '- [delivery-summary.json](delivery-summary.json) / [stage-comparison.tsv](stage-comparison.tsv)',
 f'- [S {tr("完整 1～12 子步骤","all twelve positions and children")}](S-startup/leaf-index.{lang}.md) / [D](D-detail/leaf-index.{lang}.md) / [P](P-previous/leaf-index.{lang}.md)',
 '- [S complete calls](S-startup/complete-calls.tsv) / [D calls](D-detail/complete-calls.tsv) / [P calls](P-previous/complete-calls.tsv)',
 '- [Verification](verification.md) / [Source map](source-map.md) / [Reproduction](generation/README.md)',
 f'- [{tr("旧主动通知报告","Previous notification report")}](../2026-11-08-notification/README.{lang}.md)','']
 (root/f'README.{lang}.md').write_text('\n'.join(out)+'\n')
 # Overview comparison: same scale per metric, H left / J right.
 def txt(x,y,t,size=15):return f'<text x="{x}" y="{y}" font-size="{size}">{html.escape(t)}</text>'
 b=[txt(25,38,tr('全程与 12 个位置：P 旧版 / D 细分 / S 初始化','E2E and twelve positions: P previous / D detail / S initialization'),24),txt(470,85,'HyperRaft',22),txt(1090,85,'JRaft 1.4.1',22)]
 for row,(key,profile,label) in enumerate([('e2e','probe-free',('无探针全程','Probe-free E2E'))]+[(k,'diagnostic',(str(i)+'. '+n[0],str(i)+'. '+n[1])) for i,(k,n) in enumerate(zip(KEYS,NAMES),1)]):
  y=115+row*111;b.append(txt(25,y+15,label[ix],14));scale=max(x for x in [m(v,e,key,profile) for v in V for e in ('HYPERRAFT','JRAFT')] if x is not None)
  for e,x in [('HYPERRAFT',470),('JRAFT',1090)]:
   for n,(v,color) in enumerate(zip(V,['#64748b','#d97706','#059669'])):
    value=m(v,e,key,profile);yy=y+n*29;b += [txt(x-22,yy+16,v),f'<rect x="{x}" y="{yy}" width="290" height="21" fill="#f1f5f9"/>']
    if value is not None:b.append(f'<rect x="{x}" y="{yy}" width="{value/scale*290:.2f}" height="21" fill="{color}"/>')
    b.append(txt(x+300,yy+16,ms(value)+' ms'))
 b.append(txt(25,1590,tr('三次均值，每行共用比例；资源区间重叠，不能相加。P99/P99.9=N/A。','Three-trial means, shared scale per row; overlapping resource spans are not additive. P99/P99.9=N/A.')))
 (root/f'comparison.{lang}.svg').write_text('<svg xmlns="http://www.w3.org/2000/svg" width="1550" height="1620" viewBox="0 0 1550 1620"><rect width="100%" height="100%" fill="white"/><g font-family="Arial,PingFang SC,sans-serif" fill="#0f172a">'+''.join(b)+'</g></svg>')
