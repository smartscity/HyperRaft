"""Overlay recorded global pauses without changing any measured partition."""
import html,json,sys
from pathlib import Path
from common import *
root=Path(sys.argv[1]);data=json.loads((root/'delivery-summary.json').read_text());rows=[]
for s in data['samples']:
 if not s['diagnostic']:continue
 pauses=[e for e in s['atomic']['jvmOverlaps'] if e['type']=='jdk.GCPhasePause']
 matches=[]
 for e in pauses:
  for r in s['atomic']['regions']:
   overlap=max(0,min(e['end'],r['end'])-max(e['begin'],r['begin']))
   if overlap:matches.append(dict(region=r['id'],overlapNanos=overlap,regionNanos=r['durationNanos'],begin=e['begin'],end=e['end']))
 rows.append(dict(variant=s['variant'],engine=s['engine'],trial=s['trial'],folder=s['folder'],clockP95Nanos=s['atomic']['clockAlignmentP95DeviationNanos'],pauses=matches))
(root/'jvm-pauses.json').write_text(json.dumps(rows,indent=2)+'\n')
for lang in ('zh-CN','en'):
 zh=lang=='zh-CN'
 def tr(a,b):return a if zh else b
 out=['# '+tr('JVM 暂停：代码在等 JVM 恢复，不是在一直执行','JVM pauses: waiting for the JVM to resume, not continuous execution'),'',tr('检查全部 18 次诊断记录：只有 P/H 第 1 次和 D/H 第 1 次记录到覆盖请求的 GCPhasePause。其他记录未发现不等于排除所有 JVM/调度影响。全局暂停事件没有请求线程 ID，不能只按请求线程过滤。','All 18 diagnostic recordings checked: only P/H trial 1 and D/H trial 1 contain request-overlapping GCPhasePause events. No recorded event in other trials does not exclude all JVM/scheduling effects. Global pause events lack a request thread ID and must not be filtered solely by it.'),'',f'![pause](jvm-pauses.{lang}.svg)','', '| revision | engine | trial | region | '+tr('父区间 ms','Parent ms')+' | GC ms | '+tr('对时 P95 偏差 ns','Clock P95 deviation ns')+' |','|---|---|---:|---|---:|---:|---:|']
 for row in rows:
  for p in row['pauses']:out.append(f"| {row['variant']} | {row['engine']} | {row['trial']} | {p['region']} | {ms(p['regionNanos'])} | {ms(p['overlapNanos'])} | {row['clockP95Nanos']} |")
 out += ['',tr('D 第 1 次：GC 区间相对请求为 58.964128 → 73.105494 ms；回调自身的这一个连续片段是 58.711410 → 73.134933 ms。因此 14.141366 ms 暂停完整落在 14.423523 ms 片段里。该回调还有其他片段，合计自身 14.442 ms。','D trial 1: request-relative GC interval is 58.964128 → 73.105494 ms; one continuous callback-self segment is 58.711410 → 73.134933 ms. The full 14.141366 ms pause therefore lies inside this 14.423523 ms segment. Other segments bring the callback self total to 14.442 ms.'),'',tr('对应代码位于 `HyperRaftNormalLane.lambda$submit$0`：检查结果状态、记录绑定、解码结果并完成 Future。完整回调跨过了请求结束点：墙钟 18.400303 ms、线程 CPU 1.182125 ms，含子调用和请求结束后的清理。不能把这两个完整调用数字直接分摊给上面的裁剪片段，也不能把墙钟减 CPU 一律称作 GC。','The code is `HyperRaftNormalLane.lambda$submit$0`: check status, record binding, decode the result and complete the Future. The complete callback crosses the request endpoint: 18.400303 ms wall, 1.182125 ms thread CPU, including children and post-request cleanup. Do not allocate those complete-call values to clipped segments or label all wall-minus-CPU as GC.'),'','```java','leader.writeLocally(...).whenComplete((response, failure) -> {','    try {','        // Original failure/status checks precede decoding.','        AccountStageTrace.emit("BIND", ...);','        result.complete(codec.decodeResult(request, response.body()));','    } finally {','        pending.remove(result);','    }','});','```','',tr('这是省略分支的源码摘录；暂停覆盖只说明这段代码执行期间 JVM 停住了，不证明是本方法分配触发 GC。回调中的哪次分配触发回收、为何停了 14 ms，现有事件尚不能确认。','This source excerpt omits branches. The overlap establishes that the JVM paused while this callback was active, not that this method caused the collection. The triggering allocation and why the pause lasted 14 ms remain unconfirmed.'),'',tr('处理顺序：先在报告中把暂停与业务代码时间分开解释；若继续优化，关联 GC 原因、堆变化、分配栈与安全点，再用无探针对照复验。不直接删除清理、换 GC 参数或把 GC 前移当成已验证方案。更多 GC 专项试验 NOT RUN。','Next: distinguish pause time from active code work in the report. Further optimization should correlate GC cause, heap changes, allocation stacks and safepoints, then validate probe-free controls. Removing cleanup, changing GC flags or moving GC to startup are not validated solutions. Further GC-specific experiments NOT RUN.'),'',tr('本图只是在父区间上叠加暂停，剩余颜色仍可能包含其他等待/未观测代码，不等于纯 CPU。不得将暂停再加到步骤总时间，亦不得跨试次扣除后声称实际提速。','The figure overlays pauses on parent regions. Remaining color can still contain waits/unobserved work; it is not pure CPU. Never add pauses to stage totals or subtract across trials to claim actual speedup.'),'','[Exact evidence](jvm-pauses.json) · [Raw callback event](callback-pause-evidence.json) · [Full report](README.'+lang+'.md)','']
 (root/f'jvm-pauses.{lang}.md').write_text('\n'.join(out)+'\n')
 def text(x,y,t,size=17):return f'<text x="{x}" y="{y}" font-size="{size}">{html.escape(t)}</text>'
 bits=[text(30,40,tr('JVM 暂停覆盖：红色已经包含在整条耗时内','JVM pause overlay: red is already inside the full bar'),24)]
 for i,(v,rid,label) in enumerate([('previous-notification','4.1',tr('P 第 1 次 · 4.1 状态安装','P trial 1 · 4.1 installation')),('detail-only','5.6',tr('D 第 1 次 · 5.6 结果派发','D trial 1 · 5.6 result dispatch'))]):
  s=next(s for s in data['samples'] if s['variant']==v and s['engine']=='HYPERRAFT' and s['trial']==1 and s['diagnostic'])
  r=next(r for r in s['atomic']['regions'] if r['id']==rid);ev=next(e for e in s['atomic']['jvmOverlaps'] if e['type']=='jdk.GCPhasePause');y=110+i*145;scale=900/30e6
  bits += [text(30,y-18,label),f'<rect x="30" y="{y}" width="{r["durationNanos"]*scale}" height="40" fill="#94a3b8"/>',f'<rect x="{30+(ev["begin"]-r["begin"])*scale}" y="{y}" width="{(ev["end"]-ev["begin"])*scale}" height="40" fill="#dc2626"/>',text(30,y+70,tr('总计 ','Total ')+ms(r['durationNanos'])+' ms; GC '+ms(ev['end']-ev['begin'])+' ms')]
 bits += [text(30,380,tr('共同刻度；灰色不是纯 CPU。只说明暂停发生在这里，不说明这里触发了 GC。','Shared scale; gray is not pure CPU. Pause location does not prove its trigger.'),16)]
 (root/f'jvm-pauses.{lang}.svg').write_text('<svg xmlns="http://www.w3.org/2000/svg" width="1150" height="420" viewBox="0 0 1150 420"><rect width="100%" height="100%" fill="white"/><g font-family="Arial,PingFang SC,sans-serif" fill="#0f172a">'+''.join(bits)+'</g></svg>')
