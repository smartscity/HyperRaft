"""Export exact segments and readable non-additive focused views for all trials."""
import csv,html,json,sys
from pathlib import Path
from common import *
root=Path(sys.argv[1]);d=json.loads((root/'delivery-summary.json').read_text())
with (root/'focused-segments.tsv').open('w') as f:
 w=csv.writer(f,delimiter='\t');w.writerow(['revision','engine','trial','region','view','thread','begin_ns','end_ns','duration_ns','operation'])
 for v in V:
  for e in ('HYPERRAFT','JRAFT'):
   for s in samples(d,v,e):
    for r in s['deliveryDetail']['regions']:
     for view in ('operations','methods'):
      for x in r[view]['segments']:w.writerow([v,e,s['trial'],r['id'],view,r['thread'],x['begin'],x['end'],x['durationNanos'],x['label']])
for lang in ('zh-CN','en'):
 zh=lang=='zh-CN';ix=not zh
 def tr(a,b):return a if zh else b
 out=['# '+tr('1.1、5.5、5.6：精确边界和具体工作','1.1, 5.5, 5.6: exact boundaries and actual work'),'','[focused-segments.tsv](focused-segments.tsv)','',tr('以下起止均相对 REQUEST，单位 ms。同一视图内的区间互斥并覆盖父区间；操作视图与方法视图是对同一段时间的两种解释，严禁互相相加。方法自身时间仍含未打点子调用，不等于 CPU 原子操作。','Start/end are relative to REQUEST, in ms. Each view partitions its parent exactly; operation and method views describe the same time and must never be added together. Method self still includes unobserved callees, not CPU-atomic work.'),'']
 for id in ('1.1','5.5','5.6'):
  out += ['## '+id,'']
  if id!='5.6':
   out += ['| '+tr('工作（三次均值）','Work (three-trial mean)')+' | D ms | S ms | S − D |','|---|---:|---:|---:|']
   for key in ([list(OPS)[0]] if id=='1.1' else list(OPS)[1:-1])+['UNOBSERVED']:
    a,b=[opmean(d,v,id,key) for v in ('D','S')]
    out.append(f'| {OPS[key][ix]} | {ms(a)} | {ms(b)} | {gap(b,a)} |')
   out += ['',tr('这个操作表不等于纯内存/纯线程开销：例如创建通知对象时可能触发类加载。完整调用 CPU 和 JVM 覆盖另列，不能再加到本表上。','These operation names are not exclusive memory/thread costs: creating a notification may load classes. Complete-call CPU and JVM overlays are separate, non-additive evidence.'),'']
  for v in ('D','S'):
   out += [f'### {v}','']
   for s in samples(d,v,'HYPERRAFT'):
    r=focus(s,id);out += [tr('试次','Trial')+f" {s['trial']}: {ms(r['begin'])} → {ms(r['end'])}; {ms(r['durationNanos'])} ms; `{r['thread']}`.",'', '| '+tr('方法自身时间：已减去观测到的子调用','Method self: observed children subtracted')+' | ms |','|---|---:|']
    for m,n in sorted(r['methods']['totals'].items(),key=lambda x:-x[1]):out.append(f'| `{m}` | {ms(n)} |')
    out += ['', '| '+tr('完整操作（包含内部调用，不可再加）','Complete operation (inclusive; do not add again)')+' | wall ms | CPU ms |','|---|---:|---:|---:|']
    for c in r['completeOperations']:out.append(f"| {OPS[c['stage']][ix]} | {ms(c['inclusiveNanos'])} | {ms(c['cpuNanos']) if c['cpuNanos']>=0 else 'UNKNOWN'} |")
    if not r['completeOperations']:out.append('| N/A | N/A | N/A |')
    out += ['',tr('同期 JVM 覆盖（不是可相加的原因份额）：','Aligned JVM overlays (not additive causal shares):'),'']
    overlays=sorted(r['jvmOverlays'],key=lambda e:-(min(r['end'],e['end'])-max(r['begin'],e['begin'])))[:6]
    for ev in overlays:out.append(f"- `{ev['type']}` `{ev['label']}`: {ms(max(r['begin'],ev['begin']))} → {ms(min(r['end'],ev['end']))} ms.")
    if not overlays:out.append('- '+tr('未记录到；不等于没有 JVM/调度影响。','None recorded; this does not exclude JVM/scheduling effects.'))
    global_pauses=[ev for ev in s['atomic']['jvmOverlaps'] if ev['type'] in ('jdk.GCPhasePause','jdk.SafepointBegin') and min(r['end'],ev['end'])>max(r['begin'],ev['begin'])]
    for ev in global_pauses:out.append('- '+tr('全 JVM 暂停覆盖（不要求请求线程 ID）：','JVM-wide pause overlay (not filtered by request thread ID): ')+f"`{ev['type']}` {ms(max(r['begin'],ev['begin']))} → {ms(min(r['end'],ev['end']))} ms; "+tr('已包含在上面的墙钟里，不再相加。','already inside wall time; do not add again.'))
    out.append('')
  out += [tr('JRaft 对照：1.1 的终点不同；第 5 项只有 5.1 共同结果交付区间，没有与 H 收条清理一一对应的 5.5/5.6。内部回调/解码在 J 的完整子步骤表中，不把缺失子边界写成零。','J comparison: 1.1 ends at a different boundary; J position 5 has a 5.1 delivery region, not H’s receipt-specific 5.5/5.6. Its callback/decode internals appear in the complete leaf table. Missing equivalent boundaries are not zero.'),'']
 out += ['## '+tr('启动阶段证据','Startup evidence'),'','| revision | trial | class | '+tr('比 ready 提前 ms','ms before ready')+' |','|---|---:|---|---:|']
 for v in ('D','S'):
  for s in samples(d,v,'HYPERRAFT'):
   for e in s['deliveryDetail']['startupLoads']:out.append(f"| {v} | {s['trial']} | `{e['name']}` | {ms(e['marginBeforeReady'])} |")
 (root/f'detail.{lang}.md').write_text('\n'.join(out)+'\n')
 # Exact operation bars: same scale for D and S per parent; explicit unknown gap.
 def txt(x,y,t,size=15):return f'<text x="{x}" y="{y}" font-size="{size}">{html.escape(t)}</text>'
 bits=[txt(25,35,tr('具体工作耗时：D 仅细分 / S 启动初始化','Actual operations: D detail only / S startup initialization'),24)]
 rows=[('1.1',list(OPS)[0])]+[('5.5',x) for x in list(OPS)[1:-1]]
 for row,(id,key) in enumerate(rows):
  y=85+row*92;vals=[opmean(d,v,id,key) for v in ('D','S')];scale=max(vals) or 1
  bits.append(txt(25,y+12,id+' · '+OPS[key][ix],14))
  for n,(v,x,color) in enumerate([('D',590,'#64748b'),('S',1110,'#059669')]):
   value=vals[n];bits+=[txt(x,y-12,v),f'<rect x="{x}" y="{y}" width="300" height="25" fill="#f1f5f9"/>',f'<rect x="{x}" y="{y}" width="{value/scale*300:.2f}" height="25" fill="{color}"/>',txt(x+310,y+19,ms(value)+' ms')]
 bits.append(txt(25,855,tr('每行共用比例，三次均值；不是 CPU 原子耗时。未覆盖间隙见明细；与方法/JVM 视图不可相加。','Shared scale per row, three-trial means; not CPU atomic. Gaps in detail; never add method/JVM views.'),15))
 (root/f'operations.{lang}.svg').write_text('<svg xmlns="http://www.w3.org/2000/svg" width="1550" height="890" viewBox="0 0 1550 890"><rect width="100%" height="100%" fill="white"/><g font-family="Arial,PingFang SC,sans-serif" fill="#0f172a">'+''.join(bits)+'</g></svg>')
 lines=['flowchart LR','  subgraph H["HyperRaft S"]','    direction TB']
 parts={r['id']:avg([next(x['durationNanos'] for x in s['atomic']['regions'] if x['id']==r['id']) for s in samples(d,'S','HYPERRAFT')]) for r in samples(d,'S','HYPERRAFT')[0]['atomic']['regions'] if r['id'].startswith('5.')}
 labels=[('5.1',('CPU / 内存：结果编码与 Apply 收尾','CPU / memory: encode result and finish Apply')),('5.2',('线程：发布 appliedIndex 与通知','Thread: publish appliedIndex and notice')),('5.3',('线程：通知交接至开始消费','Thread: notice handoff until consumption')),('5.4',('内存：核对任期、期限与成功条件','Memory: check term, deadline and success')),('5.5',('内存 / JVM：清理收条与准备交付','Memory / JVM: retire receipt and prepare delivery')),('5.6',('CPU / 内存：指标、Future、结果解码','CPU / memory: metrics, Future and result decode'))]
 for i,(id,label) in enumerate(labels):lines.append(f'    H{i}["{id} {label[ix]}<br/>{ms(parts[id])} ms"]')
 lines+=['    '+' --> '.join('H'+str(i) for i in range(6)),'  end','  subgraph J["JRaft S"]','    direction TB',f'    J0["{tr("CPU / 内存：状态机编码结果","CPU / memory: FSM encodes result")}"]',f'    J1["{tr("任务回调、Future、解码","Task callback, Future, decoding")}"]',f'    J2["{tr("共同第 5 项边界总计","Common position-5 total")} {ms(mean(d,"S","JRAFT","delivery"))} ms<br/>{tr("无独立 H 收条登记表；不能对齐 5.5/5.6","No H receipt ledger; no matching 5.5/5.6")}"]','    J0 --> J1 --> J2','  end','  H ~~~ J']
 (root/f'flow.delivery.{lang}.mmd').write_text('\n'.join(lines)+'\n')
