import json
from pathlib import Path
V={'P':'previous-notification','D':'detail-only','S':'startup-initialized'}
KEYS=['admission','consensus_apply','compute','install','delivery','storage_queue','storage_io','replication','commit_ready','commit_queue','commit_io','apply_dispatch']
NAMES=[('准入等待','Admission'),('接纳至业务 Apply','Accepted to business Apply'),('业务计算','Business computation'),('状态安装','State installation'),('结果交付','Result delivery'),('日志任务准备与排队','Log preparation and queue'),('Leader 日志持久化','Leader log persistence'),('首次发送至 ACK','First send to ACK'),('接纳至提交派发','Accepted to commit dispatch'),('提交任务准备与排队','Commit preparation and queue'),('提交位置持久化','Commit position persistence'),('提交派发至业务 Apply','Commit dispatch to business Apply')]
OPS={
 'WRITE_RESULT_RESERVE':('预留结果：占额度、创建通知对象、加入登记表','Reserve result: credit, notification object, ledger'),
 'WRITE_RETIRE_DEADLINE':('删除截止时间记录','Remove deadline record'),
 'WRITE_RETIRE_CLOSE':('关闭结果与通知，解除登记','Close result/notice and unregister'),
 'WRITE_RETIRE_CREDIT':('归还收条额度','Return receipt credit'),
 'WRITE_RETIRE_QUEUE_METRIC':('更新队列指标','Update queue metric'),
 'WRITE_RETIRE_CLIENT_METRIC':('更新客户端在途计数','Update client inflight metric'),
 'WRITE_RETIRE_DELIVERY_CREATE':('创建交付任务','Create delivery task'),
 'WRITE_RETIRE_DELIVERY_ENQUEUE':('放入交付列表','Append to delivery list'),
 'UNOBSERVED':('其他代码与探针间隙：尚未进一步定位','Other code and probe gaps: not further localized')}
def ms(n):return 'N/A' if n is None else f'{n/1e6:.3f}'
def gap(a,b):return 'N/A' if a is None or b is None else f'{(a-b)/1e6:+.3f} ms / {(a/b-1)*100:+.2f}%' if b else 'N/A'
def samples(data,v,e,profile='diagnostic'):
 return sorted([s for s in data['samples'] if (s['variant'],s['engine'],s['profile'])==(V[v],e,profile)],key=lambda s:s['trial'])
def avg(vals):return None if not vals or any(v is None for v in vals) else sum(vals)/len(vals)
def mean(data,v,e,key,profile='diagnostic'):
 return avg([s['e2eNanos'] if key=='e2e' else s['stages'].get(key) for s in samples(data,v,e,profile)])
def focus(s,id):return next(r for r in s['deliveryDetail']['regions'] if r['id']==id)
def opmean(data,v,id,key):return avg([focus(s,id)['operations']['totals'].get(key,0) for s in samples(data,v,'HYPERRAFT')])
