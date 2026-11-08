import json,sys
from pathlib import Path
r=Path(sys.argv[1]);d=json.loads((r/'single-summary.json').read_text())
p={s['engine']:s for s in d['samples'] if s['diagnostic'] and s['trial']==1};h,j=p['HYPERRAFT'],p['JRAFT']
def ms(n):return f'{n/1e6:.3f} ms'
for lang in ('zh-CN','en'):
 z=lang=='zh-CN'
 cases={
 'admission': (h['stages']['admission'],j['stages']['admission'],
   list(h['phase1'].values()),['调用方准备','服务入口至入队调用','入队入口至取出结束<br/>含队列操作','取出后检查、预留索引'] if z else ['Caller preparation','Server entry to offer call','Offer entry to drain exit<br/>includes queue operations','Post-drain checks and reservation'],
   [j['stages']['admission']],['请求到日志管理器<br/>内部细分 UNKNOWN'] if z else ['Request to LogManager<br/>internal split UNKNOWN']),
 'commit': (h['stages']['commit_ready'],j['stages']['commit_ready'],
   [h['phase9'][k] for k in ('beforeSend','replication','ackToDispatch')],['接纳至首次发送','发送至 ACK<br/>包含第 8 项','ACK 至提交派发'] if z else ['Accepted to first send','Send to ACK<br/>includes position 8','ACK to commit dispatch'],
   [j['phase9'][k] for k in ('beforeSend','replication','ackToDispatch')],['接纳至首次发送','发送至 ACK<br/>包含第 8 项','ACK 至提交派发'] if z else ['Accepted to first send','Send to ACK<br/>includes position 8','ACK to commit dispatch']),
 'apply': (h['stages']['apply_dispatch'],j['stages']['apply_dispatch'],
   [h['phase12'][k] for k in ('storageQueue','persistence','ownerPickup','applyHandoff')],['10. 提交任务排队','11. 提交位置持久化','协议线程确认完成','交给状态机并开始业务'] if z else ['10. Commit task queue','11. Commit position persistence','Owner picks up completion','FSM handoff to business execution'],
   [j['stages']['apply_dispatch']],['提交事件至业务开始<br/>不含独立提交位置落盘'] if z else ['Commit event to business execution<br/>no separate commit-position write']),
 'rpc': (h['stages']['replication'],j['stages']['replication'],
   [h['phase8'][k] for k in ('outboundAndReceive','followerQueue','followerPersistence','followerCompletion','returnAndLeaderConsumption')],
   ['发送至 Follower 接纳','Follower 存储排队','Follower 完整持久化','完成落盘至发送 ACK','返回及 Leader 处理'] if z else ['Send to follower acceptance','Follower storage queue','Full follower persistence','Durable to ACK send','Return and Leader consumption'],
   [j['stages']['replication']],['发送至 ACK 完整区间<br/>选中对端 UNKNOWN<br/>不能拿最快 Follower 替代'] if z else ['Full send-to-ACK interval<br/>selected peer UNKNOWN<br/>do not substitute fastest follower'])}
 for name,(ht,jt,hv,hl,jv,jl) in cases.items():
  lines=['flowchart LR']
  for prefix,total,values,labels,title in [('H',ht,hv,hl,'HyperRaft'),('J',jt,jv,jl,'JRaft 1.4.1')]:
   lines += [f'  subgraph {prefix}["{title} · {ms(total)}"]','    direction TB']
   for i,(value,label) in enumerate(zip(values,labels)):lines.append(f'    {prefix}{i}["{label}<br/>{ms(value)}"]')
   if len(values)>1:lines.append('    '+' --> '.join(f'{prefix}{i}' for i in range(len(values))))
   lines += ['  end']
  lines.append('  H ~~~ J')
  styles={'admission':['memory']*4,'commit':['memory','network','memory'],
          'apply':['memory','disk','memory','memory'],'rpc':['network','memory','disk','memory','network']}
  lines += ['  classDef memory fill:#dbeafe,stroke:#2563eb,color:#0f172a',
            '  classDef disk fill:#ffedd5,stroke:#c2410c,color:#0f172a',
            '  classDef network fill:#ede9fe,stroke:#7c3aed,color:#0f172a']
  for i,color in enumerate(styles[name]):lines.append(f'  class H{i} {color}')
  for i in range(len(jv)):lines.append(f'  class J{i} '+('network' if name=='rpc' or (name=='commit' and i==1) else 'memory'))
  (r/f'{name}.{lang}.mmd').write_text('\n'.join(lines)+'\n')
