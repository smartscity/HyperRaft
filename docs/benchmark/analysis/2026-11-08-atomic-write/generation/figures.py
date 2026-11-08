import json,html,sys
from pathlib import Path
from leaves import icon

root=Path(sys.argv[1]);summary=json.loads((root/'single-summary.json').read_text())
pair={s['engine']:s for s in summary['samples'] if s['profile']=='diagnostic' and s['trial']==1}
H,J=pair['HYPERRAFT'],pair['JRAFT']
names={
'zh-CN':['准入 / 内存与调度','接纳至业务 Apply','业务计算','安装状态','结果返回 / 观察','日志任务准备与排队','Leader 日志持久化','复制往返（含 Follower 落盘）','接纳至提交派发','提交任务排队','提交位置持久化','提交派发至业务 Apply'],
'en':['Admission / memory and scheduling','Accepted to business Apply','Business computation','State installation','Result delivery / observation','Log preparation and queue','Leader log persistence','Replication RTT incl. follower disk','Accepted to commit dispatch','Commit task queue','Commit position persistence','Commit dispatch to business Apply']}
keys=['admission','consensus_apply','compute','install','delivery','storage_queue','storage_io','replication','commit_ready','commit_queue','commit_io','apply_dispatch']
colors=['#2563eb','#475569','#059669','#059669','#2563eb','#2563eb','#c2410c','#7c3aed','#475569','#2563eb','#c2410c','#475569']
def text(x,y,t,size=16,color='#0f172a',weight='normal'):
 return f'<text x="{x}" y="{y}" font-size="{size}" fill="{color}" font-weight="{weight}">{html.escape(str(t))}</text>'
def svg(body,w,h):return f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}"><rect width="100%" height="100%" fill="#fff"/><g font-family="Arial, PingFang SC, sans-serif">'+''.join(body)+'</g></svg>'
def ms(n):return f'{n/1e6:.3f}'
for lang in names:
 zh=lang=='zh-CN'
 b=[text(30,38,'只写一条：核心位置左右对照' if zh else 'One write: core positions side by side',25,weight='bold'),
    text(30,65,'独立诊断第 1 次 · 实际毫秒 · 各行重叠，不能相加' if zh else 'Diagnostic trial 1 · actual milliseconds · overlapping rows, never sum',16),
    text(450,107,'HyperRaft',22,weight='bold'),text(1010,107,'JRaft 1.4.1',22,weight='bold')]
 ids=[0,8,11,1,5,6,7,9,10,2,3,4]
 maximum=max(s['stages'].get(keys[i],0) for s in (H,J) for i in ids)
 for row,i in enumerate(ids):
  y=143+row*62
  resource=['thread','mixed','cpu','memory','thread','thread','disk','network','mixed','thread','disk','mixed'][i]
  b += [icon(resource,28,y),text(63,y+20,f'{i+1}. {names[lang][i]}',14)]
  for engine,s,x in [('H',H,450),('J',J,1010)]:
   v=s['stages'].get(keys[i]);b.append(f'<rect x="{x}" y="{y}" width="385" height="26" rx="4" fill="#f1f5f9"/>')
   if v is None:b.append(text(x+4,y+20,'N/A',16))
   else:
    width=max(1,v/maximum*385);b.append(f'<rect x="{x}" y="{y}" width="{width:.2f}" height="26" rx="4" fill="{colors[i]}"/>');b.append(text(x+395,y+20,ms(v)+' ms',16,weight='bold'))
 b.append(text(30,925,'2 = 9 + 12；9 包含 8；12 包含 10、11。图标表示涉及的资源；不能把每行相加。' if zh else '2 = 9 + 12; 9 includes 8; 12 includes 10 and 11. Icons show resources involved; never sum these rows.',16))
 b.append(text(30,955,'JVM、类加载、操作系统抢占会影响各段；本图没有把未知部分涂成“GC 耗时”。' if zh else 'JVM, class loading and scheduling can affect all spans; unknown time is not labeled GC.',16))
 (root/f'overview.{lang}.svg').write_text(svg(b,1550,985))
 # Same request at a common scale; overlapping replica branches stay separate.
 b=[text(30,35,'这一条请求自己的时间线' if zh else 'This request’s own timeline',24,weight='bold'),
    text(30,63,'两引擎共用时间刻度；磁盘分支并行，不与主线相加。' if zh else 'Shared time scale; disk branches run in parallel and are not added to the main path.',16)]
 maxend=max(s['e2eNanos'] for s in (H,J));scale=1100/maxend
 for group,s in enumerate((H,J)):
  y0=115+group*320;b.append(text(30,y0,s['engine'],22,weight='bold'))
  for tick in range(6):
   x=330+tick*220;b.append(f'<line x1="{x}" y1="{y0+30}" x2="{x}" y2="{y0+230}" stroke="#e2e8f0"/>');b.append(text(x,y0+20,ms(maxend*tick/5),13))
  entries=[('1 → 9 → 12 → 3 → 4 → 5',None)]
  for node,io in [(s['leader'],s['leaderStorage']),*s['followers'].items()]:entries.append((('Leader' if node==s['leader'] else 'Follower')+' '+node,io))
  for row,(label,io) in enumerate(entries):
   y=y0+48+row*49;b.append(text(30,y+18,label,14))
   if io is None:
    start=0
    for i in [0,8,11,2,3,4]:
     v=s['stages'][keys[i]];x=330+start*scale;w=max(.8,v*scale)
     b.append(f'<rect x="{x}" y="{y}" width="{w}" height="24" fill="{colors[i]}"/>')
     if w>55:b.append(text(x+4,y+17,f'{i+1}: {ms(v)}',12,'white'))
     start+=v
   else:
    x=330+io['begin']*scale;w=max(.8,io['duration']*scale)
    b.append(f'<rect x="{x}" y="{y}" width="{w}" height="22" fill="#c2410c"/>')
    b.append(text(x,y+39,ms(io['duration'])+' ms',13))
    if row==1 and s['engine']=='HYPERRAFT':
     begin=s['milestonesNanos']['commit']+s['phase12']['storageQueue'];v=s['phase12']['persistence'];cx=330+begin*scale
     b.append(f'<rect x="{cx}" y="{y}" width="{max(.8,v*scale)}" height="22" fill="#ea580c"/>')
     b.append(text(cx,y+39,('提交 ' if zh else 'Commit ')+ms(v)+' ms',13))
  sx=330+s['milestonesNanos']['sent']*scale
  b.append(f'<line x1="{sx}" y1="{y0+42}" x2="{sx}" y2="{y0+230}" stroke="#7c3aed" stroke-dasharray="4 4"/>')
  b.append(text(sx,y0+258,('首次发送 ' if zh else 'First send ')+ms(s['milestonesNanos']['sent'])+' ms',13,'#7c3aed'))
 b.append(text(30,765,'第 1 次诊断全程：H '+ms(H['e2eNanos'])+' ms / J '+ms(J['e2eNanos'])+' ms' if zh else 'Diagnostic trial 1 E2E: H '+ms(H['e2eNanos'])+' ms / J '+ms(J['e2eNanos'])+' ms',17))
 b.append(text(30,795,'细段精确数值见正文；色条长度使用同一比例，短段不强行放大。' if zh else 'Exact short-span values are in the report; bar lengths use one scale without magnification.',15))
 (root/f'timeline.{lang}.svg').write_text(svg(b,1550,825))
 m=['flowchart LR']
 for prefix,s,title in [('H',H,'HyperRaft'),('J',J,'JRaft 1.4.1')]:
  m += [f'  subgraph {prefix}["{title}"]','    direction TB']
  for i in [0,8,11,2,3,4]:m.append(f'    {prefix}{i+1}["{i+1}. {names[lang][i]}<br/>{ms(s["stages"][keys[i]])} ms"]')
  m.append('    '+' --> '.join(f'{prefix}{i+1}' for i in [0,8,11,2,3,4]));m.append('  end')
 m.append('  H ~~~ J');(root/f'flow.{lang}.mmd').write_text('\n'.join(m)+'\n')
