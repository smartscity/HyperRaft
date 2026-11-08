"""Explain observed gains, regressions and bounded startup ownership in plain language."""
import json,sys,statistics
from pathlib import Path
root=Path(sys.argv[1]);d=json.loads((root/'preload-summary.json').read_text())
loads=json.loads((root/'startup-evidence.json').read_text())
def samples(v,e,p='diagnostic'):return [s for s in d['samples'] if (s['variant'],s['engine'],s['profile'])==(v,e,p)]
V=['cold-control','startup-default','explicit-preload'];E=['HYPERRAFT','JRAFT']
def val(s,k):
 if k=='e2e':return s['e2eNanos']/1e6
 if k=='1.4':return next(r['durationNanos']/1e6 for r in s['atomic']['regions'] if r['id']=='1.4')
 return s['stages'][k]/1e6
def avg(v,e,k,p='diagnostic'):return statistics.mean(val(s,k) for s in samples(v,e,p))
def pct(a,b):return (b-a)/a*100
def one(v,e):return next(s for s in samples(v,e) if s['trial']==1)
def overlap(s,rid,name):
 r=next(x for x in s['atomic']['regions'] if x['id']==rid)
 return max([max(0,min(x['end'],r['end'])-max(x['begin'],r['begin']))/1e6 for x in s['atomic']['jvmOverlaps'] if x['type']=='jdk.ClassLoad' and x['thread']==r['thread'] and x.get('loadedClass')==name]+[0])
rows=[(1,'admission'),(9,'commit_ready'),(12,'apply_dispatch'),(3,'compute'),(4,'install'),(5,'delivery')]
h0,hs,hb=[avg(v,E[0],'e2e','probe-free') for v in V];j0,js,jb=[avg(v,E[1],'e2e','probe-free') for v in V]
ha=one(V[0],E[0]);h=one(V[1],E[0]);b=one(V[2],E[0])
exclusions=[dict(name=s['name'],events=s.get('postRequestHigherIndexSends',[])) for s in d['samples'] if s.get('postRequestHigherIndexSends')]
(root/'request-scope-evidence.json').write_text(json.dumps(exclusions,indent=2)+'\n')
for lang in ('zh-CN','en'):
 zh=lang=='zh-CN'
 def tr(c,e):return c if zh else e
 headline=tr(
  f'**已证实指定类型的首次加载移到了启动阶段，但默认启动尚未证明能稳定加快无探针首笔。** H 无探针三次平均 A {h0:.3f} → S {hs:.3f} ms（{pct(h0,hs):+.2f}%）；B 为 {hb:.3f} ms（相对 A {pct(h0,hb):+.2f}%）。B 的 J 为 {jb:.3f} ms，H 仍多 {hb-jb:.3f} ms，约为 J 的 {hb/jb:.2f} 倍。',
  f'**Named first-use class loading moved to startup, but default startup has not demonstrated a consistent probe-free first-write gain.** H three-trial probe-free mean is A {h0:.3f} → S {hs:.3f} ms ({pct(h0,hs):+.2f}%); B is {hb:.3f} ms ({pct(h0,hb):+.2f}% versus A). B J is {jb:.3f} ms: H remains {hb-jb:.3f} ms higher, or {hb/jb:.2f} times J.')
 out=['# '+tr('结论、逐项收益与实际验证','Findings, stage changes and actual validation'),'',headline,'',
  tr('这是 3 次独立首笔的样本描述，不是统计显著性或稳态结论。H 默认启动前两次略快，第三次从 55.917 增至 68.714 ms，把平均值拉高；B 也不是每次都快，第二次从 A 的 45.865 增至 57.925 ms。不能挑两次好看的样本宣布稳定收益。',
     'These are three independent first-write observations, not statistical significance or steady-state conclusions. H default startup is slightly faster in the first two trials, but trial 3 rises from 55.917 to 68.714 ms and raises the mean. B is not faster every time either: trial 2 rises from A 45.865 to 57.925 ms. Do not select only favorable samples.'),'',
  '## '+tr('1. 默认启动到底解决了什么','1. What default startup actually fixes'),'',
  tr('以前，第一条请求取出后才第一次创建 Appends 处理对象，触发类加载；第一次账户 Apply 才加载 AccountComputation。现在前者由 Runtime 在副本组装时初始化，后者由账户应用在状态机构造时初始化。两边账户构造相同；Runtime 不依赖账户应用。','Previously, extracting the first request created the first Appends work object and triggered loading; first account Apply loaded AccountComputation. Runtime now initializes the former during replica assembly, and the account application initializes the latter during state-machine construction. Both account adapters use the same preparation; Runtime has no account dependency.'),'',
  tr('全部 S/B 诊断样本都确认：上述类加载结束早于业务就绪，且领先量大于记录时钟对齐误差。验证同时要求首次请求前账户历史为空、没有 prepare/apply；每个副本最终恰好执行一次。不是偷偷写一笔再开始计时。','All S/B diagnostic samples confirm that named class loading ends before readiness by more than the observed clock-alignment uncertainty. Qualification also requires empty pre-request history and no prepare/apply; each replica ultimately executes exactly once. No hidden warmup write precedes measurement.'),'',
  '| '+tr('指标（三次诊断平均）','Metric (three diagnostic trials)')+' | A ms | S ms | B ms | S − A | B − A |','|---|---:|---:|---:|---:|---:|']
 for label,e,k in [('H 1.4',E[0],'1.4'),('H 3',E[0],'compute'),('J 3',E[1],'compute')]:
  a,s,c=[avg(v,e,k) for v in V]
  out.append(f'| {label} | {a:.3f} | {s:.3f} | {c:.3f} | {s-a:+.3f} ms / {pct(a,s):+.2f}% | {c-a:+.3f} ms / {pct(a,c):+.2f}% |')
 out += ['',tr('J 的 1.4 没有相同测量终点，仍为 N/A；不是 J 没做索引分配。S 的 1.4 已没有原先 Appends 加载事件，但不等于全部剩余时间都是 CPU。第 1 次 reserve 的墙钟 1.816 ms、完整调用 CPU 0.066 ms；差值不能自动命名为 GC、锁或操作系统调度。B 同调用墙钟 0.041 ms。这里只能确认时间发生在该调用里，不能把 B/S 差异继续都归给类加载。',
     'J has no same-boundary 1.4 measurement, so it remains N/A, not absence of indexing. S 1.4 no longer contains the previous Appends load, but its remainder is not pure CPU. Trial-1 reserve has 1.816 ms wall and 0.066 ms complete-call CPU; their difference is not automatically GC, locking or OS scheduling. B wall is 0.041 ms. This locates time inside the call without assigning the entire B/S difference to loading.'),'',
  tr('第 3 项剩余仍会波动：三个副本共享一个 JVM，可能由不同副本先触发公共 helper / lambda；提前初始化类也不等于提前执行算法或完成 JIT。S 的 H 第 3 项从 0.035 到 5.725 ms，不能把最小一次当成所有冷首笔的正常值。',
     'Position 3 still varies: three replicas share a JVM, and different replicas may first trigger shared helpers or lambdas. Class initialization neither executes the algorithm nor finishes JIT. S H position 3 ranges from 0.035 to 5.725 ms; its minimum is not the normal value for every cold first write.'),'',
  '## '+tr('2. 哪些地方变好，哪些反而退步','2. Where observations improve or regress'),'',
  tr('下表只列互不重叠的主线步骤，数字为诊断三次平均；负数更短，正数更长。这些是各方案的实测变化，不是每项变化都已证明由初始化单独造成，更不能拿来解释另一个无探针请求。',
     'The table lists non-overlapping main-path positions using three-trial diagnostic means. Negative is shorter, positive longer. These are observed changes, not proof that initialization exclusively caused each one, and cannot explain a separate probe-free request.'),'',
  '| Engine | '+tr('步骤','Position')+' | A ms | S ms | B ms | S − A ms | B − S ms |','|---|---:|---:|---:|---:|---:|---:|']
 for e in E:
  for pos,k in rows:
   a,s,c=[avg(v,e,k) for v in V]
   out.append(f'| {e} | {pos} | {a:.3f} | {s:.3f} | {c:.3f} | {s-a:+.3f} | {c-s:+.3f} |')
 out += ['',tr('H 默认 S 的收益集中在第 1、3 项；第 12、5 项均值反而增加。额外 B 相对 S 主要缩短 12、1、5；但第 9 项和状态安装第 4 项均值增加。第 6 项 B/S 也增加 2.759 ms，它已经包含在更大的路径视图里，不能重复加到全程。',
     'H S gains concentrate in positions 1/3, while 12/5 means increase. Additional B versus S mainly shortens 12/1/5, but 9 and installation position 4 increase. Position 6 also rises by 2.759 ms; it is already inside a larger path view and must not be added again to E2E.'),'',
  tr('默认 S 第 12 项的第 1 次仍在加载 AccountCodec$Reader，重叠 6.285 ms；解码及读取字段共 10.372 ms。这是已经在执行解码准备，不是纯粹“等线程”。B 提前加载 Reader 后，这个加载事件不再落在请求里，但仍有 DataInputStream / lambda 等首次路径，因此不能声称解码已完全预热。',
     'S position 12 in trial 1 still loads AccountCodec$Reader, overlapping 6.285 ms; decoding and field reading total 10.372 ms. This is active decoding preparation, not simply waiting for a thread. B moves Reader loading before the request but still encounters DataInputStream/lambda first-use paths; decoding is not fully warmed.'),'',
  '## '+tr('3. 为什么仍比 JRaft 慢，下一步具体做什么','3. Remaining JRaft gaps and specific next steps'),'',
  '| '+tr('B 诊断主线（三次平均）','B diagnostic main path (three-trial mean)')+' | H ms | J ms | H − J ms |','|---|---:|---:|---:|']
 for pos,k in rows:
  hh,jj=[avg(V[2],e,k) for e in E]
  out.append(f'| {pos} | {hh:.3f} | {jj:.3f} | {hh-jj:+.3f} |')
 out += ['',tr('**先补仍然发生在首笔里的初始化，但按所属组件分别验证。** B 第 1 次的 9.1 为 16.640 ms：准备存储任务的 submitAppend 自身 8.518 ms，其中同线程加载 StorageWrite$Append 重叠 4.942 ms；AppendReplicationPlan$Offer 也在这里加载，重叠 1.015 ms。这些类型不在本轮 B 的有限清单中。这里尚在构造任务，不是磁盘已经写了 8 ms。下一轮可将这两个 Runtime 自有类型放到组装阶段；账户 Reader/Writer 应由账户 codec 的启动构造负责，不能塞进 Runtime。每组独立对照，不用假业务请求预热。**这些新增候选本轮 NOT RUN。**',
     '**Next isolate initialization still occurring on the first request, by component owner.** B trial-1 9.1 is 16.640 ms: submitAppend self wall is 8.518 ms, with 4.942 ms overlapping same-thread StorageWrite$Append loading. AppendReplicationPlan$Offer loading overlaps another 1.015 ms there. These types are outside this B catalog. This is task construction, not eight milliseconds already writing disk. A next experiment can prepare these Runtime-owned types during assembly; account Reader/Writer belongs to codec startup construction, not Runtime. Test each group independently without fake business warmup. **These additional candidates are NOT RUN.**'),'','**'+tr('再处理真实交接和结果返回。','Then address handoff and result observation.')+'** '+tr('B 第 1 次 1.4 已降到 0.616 ms，但第 1 项总计仍有 9.707 ms：1.1 为 5.607、1.2 为 1.653、1.3 为 1.832 ms。1.1 仍有 3.303 ms 未覆盖，1.3 混合了发布 / 消费交接；不能再说它们都在等 Appends 加载。第 5 项的轮询与结果编解码差额也仍在。先补这些边界的轻量关联，再独立试完成通知与轮询，保留同样回执、失败和换 Leader 语义。',
     'B trial-1 1.4 is only 0.616 ms, but admission remains 9.707 ms: 1.1 is 5.607, 1.2 is 1.653 and 1.3 is 1.832 ms. Position 1.1 retains 3.303 ms uncovered, and 1.3 mixes publication/consumer handoff; these are not all waiting for Appends loading. Position 5 still differs in polling and result codecs. Add lightweight correlation at these boundaries, then independently test notification versus polling while preserving receipt, failure and leadership semantics.'),'',
  tr('**提交文件是另一种原因，预加载解决不了。** H 仍需第 10、11 项才能进入 Apply，B 第 11 项平均 2.032 ms；J 当前路径没有对应独立提交文件写。是否合并这次写，要另审恢复边界并测崩溃恢复，不属于本轮类初始化修复。',
     '**The commit file is a different dependency that preloading cannot remove.** H still passes through 10/11 before Apply; B position 11 averages 2.032 ms. J has no corresponding standalone commit-file write. Coalescing it requires a separate recovery-boundary design and crash-recovery validation, outside this initialization change.'),'',
  tr('**默认 S 的无探针退步，具体发生在哪一步仍是 UNKNOWN。** 无探针对照没有 1～12 事件，不能把另一个带深探针 JVM 的分段时间套上去。需要保留真正无探针对照，增加独立重复与低成本时间点来验证；不能为了报告好看去掉第三次，也不能仅凭三个样本宣布默认方案必然退步。',
     '**The precise stage behind the probe-free S regression remains UNKNOWN.** Probe-free controls have no 1–12 events; a different deeply instrumented JVM cannot supply their breakdown. Keep true probe-free controls and add independent repetitions plus low-cost timestamps for validation. Do not remove trial 3 or claim inevitable default regression from three samples.'),'',
  '## '+tr('4. 决策与已尝试范围','4. Decisions and tested scope'),'',
  '| '+tr('方案 | 已证实 | 未证实 / 决策','Option | Established | Unproven / decision')+' |','|---|---|---|',
  '| S | '+tr('指定 Runtime / 账户类在就绪前加载；1.4、3 诊断下降','Named Runtime/account types load before readiness; diagnostic 1.4/3 decrease')+' | '+tr('保留启动职责修正；不宣称默认无探针稳定提速或追平 J','Retain startup responsibility correction; do not claim consistent probe-free gains or J parity')+' |',
  '| B | '+tr('双方有限清单预加载；H 无探针均值下降 20.29%','Symmetric finite preload; H probe-free mean decreases 20.29%')+' | '+tr('仍有单次退步和遗漏类型；保留为显式实验，不把全部清单塞进生产 Runtime','Individual regressions and uncovered types remain; keep explicit experiment, not a blanket production Runtime catalog')+' |',
  '| '+tr('旧 T1 / T3 / T6','Historical T1 / T3 / T6')+' | '+tr('原持续负载报告保留','Original sustained-load reports preserved')+' | '+tr('本轮未重试；不能用来否定所有通知、批次或锁方案','Not rerun here; do not reject all notification, batching or lock approaches')+' |','',
  '## '+tr('5. 实际完成的验证与来源','5. Actual validation and provenance'),'',
  tr('最终 [Actions 42468333347](https://github.com/smartscity/HyperRaft/actions/runs/42468333347) 成功；测量源码 d81961d，计时矩阵耗时 396.777 s，36/36 首笔、18/18 原子轨迹，远端独立复算通过。报告提交只增加离线文档和证据，不改变被测生产 / Java 实现。',
     'Final [Actions 42468333347](https://github.com/smartscity/HyperRaft/actions/runs/42468333347) succeeds at d81961d. The matrix takes 396.777 s: 36/36 first writes, 18/18 atomic traces, with independent remote reduction passing. The report commit adds offline documentation/evidence without changing measured production or Java implementation.'),'',
  tr('本轮重新执行：134 Python 检查、6 个 normalStageTest、7 个 singleWriteTest，全部通过。完整 clean build / 153 门禁来自刚完成的 e271510 / run 42466112398：791 个 Java 用例执行通过，0 失败 / 错误，另有 5 个在标准 test 中条件跳过的原生占位；对应原生任务单独通过。198 个集成测试包含在完整测试内。继承时校验源码不变、artifact 哈希、JUnit 与门禁状态，不把它说成 d81961d 又跑了一次全量测试。',
     'Fresh checks: 134 Python tests, six normalStageTest and seven singleWriteTest executions pass. The completed clean build / 153 gates come from e271510, run 42466112398: 791 Java executions passed, zero failures/errors, plus five conditional native placeholders skipped in standard test; explicit native tasks pass. The 198 integration tests are included. Inheritance verifies unchanged source, artifact hash, JUnit and gates; it is not represented as a second full suite at d81961d.'),'',
  tr('保留三次失败 / 未完成运行：两次 Gradle 下载失败，另一次 20/36 时被请求结束后的更高索引发送误判。修复后完整重跑，未拼接样本。归因器只将请求结束后的无业务绑定、更高索引发送单列；请求内换 Leader、同索引重发仍拒绝。原始事件未删除。',
     'Three failed/incomplete runs remain: two Gradle download failures and one 20/36 matrix rejected due to a later higher-index send. The corrected matrix is rerun in full without combining samples. Only later unbound higher-index sends are separated; in-request leadership changes and target-index replays remain rejectable. Raw events are not deleted.'),'',
  f"- [Artifact 13612971683](https://github.com/smartscity/HyperRaft/actions/runs/42468333347/artifacts/13612971683): 117760711 bytes; SHA-256 `88cbc5d9aac398bb063082e6b13dba69c87e73a3007e1dfefb912a03e711f73d`.",
  '- [Startup load evidence](startup-evidence.json) / [Request scope evidence](request-scope-evidence.json)',
  '- [Raw manifest](../../evidence/2026-11-08-preload/42468333347/manifest.json) / [Measurement receipt](../../evidence/2026-11-08-preload/42468333347/receipt.json)',
  '- [Inherited gate](../../evidence/2026-11-08-preload/42468333347/inherited-gate.json) / [Full gate report](../../evidence/2026-11-08-preload/42466112398/gate-results.md)',
  '- [Local verification](../../evidence/2026-11-08-preload/42468333347/validation.json)',
  '- ['+tr('完整十二步骤报告','Complete twelve-position report')+f'](README.{lang}.md)','']
 (root/f'findings.{lang}.md').write_text('\n'.join(out))
 p=root/f'README.{lang}.md';text=p.read_text();marker='## '+tr('总：先看全程，再看核心资源位置','Overview: E2E first, then core resource positions')
 if headline not in text:text=text.replace(marker,headline+'\n\n'+marker,1)
 p.write_text(text)
