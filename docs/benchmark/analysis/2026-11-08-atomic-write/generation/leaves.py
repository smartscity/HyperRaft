"""Render measured method leaves; icons denote resource involvement, not attribution."""
import html,json,sys
from pathlib import Path

root=Path(sys.argv[1]);data=json.loads((root/'single-summary.json').read_text())
pair={s['engine']:s for s in data['samples'] if s['profile']=='diagnostic' and s['trial']==1}
catalog={
'UNOBSERVED':('未被方法探针覆盖的时间','Time outside observed methods','unknown'),
'LeaderLogReservations.reserve':('分配索引、创建日志并绑定请求','Reserve indexes and bind requests','memory'),
'LeaderAppendFlow.append':('检查请求与接纳的其余工作','Remaining admission checks / work','memory'),
'LeaderAppendFlow.persist':('准备存储及复制的其余工作','Remaining storage / replication preparation','thread'),
'ReplicaInboxWork$Appends.execute':('交给接纳处理器的其余工作','Remaining append-handler dispatch work','thread'),
'ReplicaInbox.appendWork':('取出后整理并创建处理对象','Finish extraction and create handler','memory'),
'ReplicaInbox.enqueueOwnedAppend':('把请求发布到有界队列','Publish request to bounded queue','thread'),
'OrderedStorageQueue.submit':('放入存储队列并通知消费者','Enqueue storage work and signal consumer','thread'),
'ReplicaStorage.submit':('创建存储票据与入队的其余工作','Remaining storage ticket / enqueue work','memory'),
'ReplicaStorage.submitAppend':('构建日志存储任务','Build append storage task','memory'),
'ReplicaStorage.submitCommit':('构建提交位置存储任务','Build commit storage task','memory'),
'LeaderReplicationFlow.prepareAppend':('登记可复制日志','Register replication work','memory'),
'LeaderReplicationFlow.sendAppend':('安排复制的其余工作','Remaining replication scheduling work','network'),
'LeaderReplicationFlow.advanceCommit':('推进提交位置','Advance commit position','memory'),
'ReplicaPeerChannel.replicate':('准备对端复制请求','Prepare peer replication request','network'),
'FileLogStorage.append':('日志存储调用的其余工作','Remaining log storage work','disk'),
'FileLogStorage.publish':('发布持久化状态的其余工作','Remaining durable state publication','disk'),
'FileLogStorage.commit':('更新提交记录的其余工作','Remaining commit record update','disk'),
'LogSegment.append':('写日志段的其余工作','Remaining log segment append work','disk'),
'LogRecordCodec.encode':('编码日志记录','Encode log record','cpu'),
'DurableLogMetadata.save':('编码与保存持久化元数据','Encode / save durable metadata','disk'),
'AtomicStorageFile.replace':('打开文件、替换与关闭等其余工作','Remaining open / replace / close work','disk'),
'DurableFileIo$1.write':('调用 FileChannel 写入','FileChannel write call','disk'),
'DurableFileIo$1.force':('调用 force 等待持久化','FileChannel force call','disk'),
'AccountComputation.prepare':('计算账户结果、构建变更集合','Compute account result / change set','cpu'),
'AccountComputation.result':('读取计算结果','Read computed result','memory'),
'AccountStateMachine.applyRequest':('账户执行入口的其余工作','Remaining account execution work','cpu'),
'AccountStateMachine.install':('安装账户状态的其余工作','Remaining account state installation','memory'),
'AccountHistoryPolicy$2.install':('安装共享历史记录','Install shared account history','memory'),
'ReceiptHistory.copyOf':('创建回执历史副本','Copy receipt history','memory'),
'ReceiptHistory.add':('加入账户回执','Add receipt','memory'),
'ReceiptHistory.get':('查找账户回执','Find receipt','memory'),
'OutboxHistory.copyOf':('创建事件历史副本','Copy outbox history','memory'),
'OutboxHistory.addEvent':('加入账户事件','Add outbox event','memory'),
'AccountCodec.encode':('请求编码的其余工作','Remaining request encoding','cpu'),
'AccountCodec.decode':('请求解码的其余工作','Remaining request decoding','cpu'),
'AccountCodec.writeRequest':('写出请求字段','Serialize request fields','cpu'),
'AccountCodec.readRequest':('读入请求字段','Deserialize request fields','cpu'),
'AccountCodec.encodeResult':('结果编码的其余工作','Remaining result encoding','cpu'),
'AccountCodec.decodeResult':('结果解码的其余工作','Remaining result decoding','cpu'),
'AccountCodec.writeResult':('写出结果字段','Serialize result fields','cpu'),
'AccountCodec.readResult':('读入结果字段','Deserialize result fields','cpu'),
'HyperRaftNormalLane.submit':('客户端提交入口的其余工作','Remaining client submission work','thread'),
'HyperRaftNormalLane.poll':('检查完成状态、取回结果','Poll completion and retrieve result','thread'),
'JraftAccountLane.submit':('JRaft 提交适配器的其余工作','Remaining JRaft lane submission','thread'),
'JraftAccountReplica.append':('JRaft 任务构建与结果回调','JRaft task creation / result callback','memory'),
'NodeImpl.apply':('向 Disruptor 发布请求','Publish request to Disruptor','thread'),
'NodeImpl.executeApplyingTasks':('请求检查与日志任务构建','Validate requests and build log task','memory'),
'LogManagerImpl.appendEntries':('分配索引、内存登记与磁盘发布','Index / cache / disk publication','memory'),
'LogManagerImpl.checkAndResolveConflict':('检查索引及日志冲突','Check indexes and log conflicts','memory'),
'LogManagerImpl.setDiskId':('登记持久化位置','Record durable position','memory'),
'RocksDBLogStorage.appendEntries':('组织 RocksDB 写入的其余工作','Remaining RocksDB append preparation','memory'),
'RocksDBLogStorage.executeBatch':('组织写批次的其余工作','Remaining write-batch preparation','memory'),
'RocksDBLogStorage.addDataBatch':('编码日志并加入 WriteBatch','Encode and add entries to WriteBatch','cpu'),
'RocksDB.write':('RocksDB 写调用（含 native 内部）','RocksDB write including native internals','disk'),
'Replicator.sendEntries':('准备并发送复制消息','Prepare and send replication message','network'),
'Replicator.fillCommonFields':('填写复制消息公共字段','Fill replication message fields','memory'),
'Replicator.onAppendEntriesReturned':('处理复制响应','Handle replication response','network'),
'BallotBox.commitAt':('统计多数派并推进提交','Count quorum and advance commit','memory'),
'FSMCallerImpl.onCommitted':('发布状态机执行任务','Publish state-machine work','thread'),
'FSMCallerImpl.doCommitted':('状态机推进的其余工作','Remaining state-machine progression','thread')}
names={
'1.1':('调用端准备至服务入口','Caller preparation to ingress'),
'1.2':('服务入口至发布队列','Ingress to queue publication'),
'1.3':('发布入口至取出完成（混合区间）','Publication entry to drain completion (mixed)'),
'1.4':('取出后至索引预留完成','Extraction to completed reservation'),
'3.1':('账户计算','Account computation'),'4.1':('账户状态安装','Account state installation'),
'5.1':('状态安装后至执行标记 / 回调','After installation to apply marker / callback'),
'5.2':('执行完成至客户端观察到结果','Applied to client result observation'),
'6.1':('接纳至存储开始（准备与交接）','Accepted to storage start (preparation / handoff)'),
'7.1':('Leader 日志存储调用','Leader log storage call'),
'8.1':('首次发送至对端接收','First send to follower receive'),
'8.2':('对端接收至开始存储','Follower receive to storage start'),
'8.3':('对端日志持久化','Follower log persistence'),
'8.4':('对端落盘完成至回 ACK','Follower persistence to ACK send'),
'8.5':('回 ACK 至 Leader 确认','ACK return to leader consumption'),
'9.1':('接纳至首次发送','Accepted to first send'),'9.2':('首次发送至 ACK（引用第 8 项）','First send to ACK (position 8)'),
'9.3':('ACK 至提交派发','ACK to commit dispatch'),
'10.1':('提交任务准备与交接','Commit work preparation and handoff'),
'11.1':('提交位置持久化','Commit position persistence'),
'12.1':('提交至账户计算开始','Commit to account computation'),
'12.3':('持久化完成至协议线程确认','Durability to protocol-thread acknowledgement'),
'12.4':('协议确认至账户计算开始','Protocol acknowledgement to account computation')}
resources={'network':('网络路径','Network path','#7c3aed'),'disk':('磁盘调用','Disk call','#c2410c'),
'memory':('内存操作','Memory work','#047857'),'thread':('线程交接','Thread handoff','#2563eb'),
'cpu':('计算 / 编码','Compute / codec','#0e7490'),'lock':('锁等待','Lock wait','#be123c'),
'jvm':('JVM 事件','JVM event','#b45309'),'unknown':('未定位','Unresolved','#64748b'),
'mixed':('多资源父区间','Mixed-resource parent','#475569')}
def short(method):return '.'.join(method.split('.')[-2:]) if method!='UNOBSERVED' else method
def entry(method):return catalog.get(short(method),(short(method),short(method),'unknown'))
def label(region,lang,engine):
 id=region['id'];zh=lang=='zh-CN'
 if engine=='HYPERRAFT' and id in ('12.1','12.2'):
  return {'12.1':('提交任务准备与交接（引用第 10 项）','Commit preparation / handoff (position 10)'),
          '12.2':('提交位置持久化（引用第 11 项）','Commit persistence (position 11)')}[id][not zh]
 if id.startswith('8.F'):return ('旁路：Follower 存储（不相加）' if zh else 'Side branch: follower storage (do not add)')
 if engine=='JRAFT' and id in ('1.1','1.2','8.1'):
  return {'1.1':('调用至 Disruptor 发布返回边界','Caller to Disruptor publication-return boundary'),
          '1.2':('发布返回边界至日志管理器入口','Publication-return boundary to log manager'),
          '8.1':('整段复制往返；ACK 对端未关联','Whole replication RTT; ACK peer unknown')}[id][not zh]
 return names[id][not zh]
def txt(x,y,s,size=15,color='#0f172a',weight='normal'):
 return f'<text x="{x}" y="{y}" font-size="{size}" fill="{color}" font-weight="{weight}">{html.escape(str(s))}</text>'
def icon(kind,x,y):
 color=resources[kind][2]
 paths={'network':'<path d="M5 6L19 6L12 18Z"/><circle cx="5" cy="6" r="3"/><circle cx="19" cy="6" r="3"/><circle cx="12" cy="18" r="3"/>',
 'disk':'<path d="M3 5v14c0 4 18 4 18 0V5M3 12c0 4 18 4 18 0"/><ellipse cx="12" cy="5" rx="9" ry="3"/>',
 'memory':'<rect x="3" y="5" width="18" height="14" rx="2"/><path d="M7 9v6M12 9v6M17 9v6M6 21v-2M12 21v-2M18 21v-2"/>',
 'thread':'<path d="M2 6h18l-4-4M20 6l-4 4M22 18H4l4-4M4 18l4 4"/>',
 'cpu':'<rect x="6" y="6" width="12" height="12" rx="2"/><path d="M8 1v5M16 1v5M8 18v5M16 18v5M1 8h5M1 16h5M18 8h5M18 16h5"/>',
 'lock':'<rect x="5" y="10" width="14" height="12" rx="2"/><path d="M8 10V6a4 4 0 0 1 8 0v4M12 14v4"/>',
 'jvm':'<path d="M4 10h14v8c0 5-14 5-14 0ZM18 11h3v5h-3M7 7l2-3-2-3M13 7l2-3-2-3"/>',
 'unknown':'<circle cx="12" cy="12" r="10"/><path d="M8 8a4 4 0 0 1 8 0c0 3-4 2-4 6M12 17v2"/>',
 'mixed':'<rect x="2" y="2" width="14" height="6" rx="1"/><rect x="5" y="9" width="14" height="6" rx="1"/><rect x="8" y="16" width="14" height="6" rx="1"/>'}
 return f'<g transform="translate({x},{y})" fill="none" stroke="{color}" stroke-width="1.7">{paths[kind]}</g>'
def svg(body,w,h):return f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}"><rect width="100%" height="100%" fill="white"/><g font-family="Arial, PingFang SC, sans-serif">'+''.join(body)+'</g></svg>'
def ms(n):return f'{n/1e6:.3f}'

for lang in ('zh-CN','en'):
 zh=lang=='zh-CN';body=[txt(30,35,'资源图标：表示参与的工作，不等于独占耗时' if zh else 'Resource icons: involved work, not exclusive cost',22,weight='bold')]
 for i,(k,v) in enumerate(resources.items()):
  x=35+(i%4)*355;y=65+(i//4)*65;body += [icon(k,x,y),txt(x+35,y+19,v[not zh],17)]
 (root/f'legend.{lang}.svg').write_text(svg(body,1470,270))
 detail=['# '+('原子子步骤完整索引' if zh else 'Complete measured leaf index'),'',
  '每行是父区间中最深已测方法的自身墙钟耗时；父方法已扣除已测子方法。未知部分保留。CPU 只在完整调用表中，不能按墙钟比例切分。' if zh else 'Each row is deepest observed method self wall within its parent. Instrumented children are excluded. Residue stays explicit. CPU is only available for complete calls, never prorated.', '']
 for position in [1,3,4,5,6,7,8,9,10,11,12]:
  panels=[];maxheight=0
  selected={e:[r for r in s['atomic']['regions'] if r['id'].startswith(str(position)+'.') and r['additiveToParent']] for e,s in pair.items()}
  if position==12:
   references=[dict(r,id={'10.1':'12.1','11.1':'12.2'}[r['id']]) for r in pair['HYPERRAFT']['atomic']['regions'] if r['id'] in ('10.1','11.1')]
   selected['HYPERRAFT']=references+selected['HYPERRAFT']
  maximum=max([r['durationNanos'] for regs in selected.values() for r in regs]+[1])
  for engine,x in [('HYPERRAFT',30),('JRAFT',770)]:
   y=135;panels.append(txt(x,y,engine,22,weight='bold'));y+=30
   if not selected[engine]:
    panels.append(txt(x,y,'N/A；未单独测量或使用不同机制' if zh else 'N/A; not separately measured / different mechanism'));y+=40
   for r in selected[engine]:
    title=f"{r['id']}  {label(r,lang,engine)}"
    panels += [txt(x,y,title,15,weight='bold'),txt(x+595,y,ms(r['durationNanos'])+' ms',15,weight='bold')];y+=27
    leaves=sorted(r['selfByMethod'].items(),key=lambda item:-item[1]);shown=leaves[:6]
    if len(leaves)>6:shown.append(('OTHER',sum(v for _,v in leaves[6:])))
    for leaf_number,(method,cost) in enumerate(shown,1):
     name,english,kind=entry(method)
     if method=='OTHER':name,english,kind='其余已测方法（详表）','Other observed methods (see index)','unknown'
     if r['kind']=='HANDOFF':name,english,kind='操作与交接的混合区间，内部未拆','Mixed operations / handoff; unsplit','thread'
     panels += [icon(kind,x,y-16),txt(x+32,y,f'{r["id"]}.{leaf_number} '+(name if zh else english),13),
       f'<rect x="{x+32}" y="{y+6}" width="500" height="13" rx="3" fill="#f1f5f9"/>',
       f'<rect x="{x+32}" y="{y+6}" width="{cost/maximum*500:.2f}" height="13" rx="3" fill="{resources[kind][2]}"/>',
       txt(x+550,y+17,ms(cost)+' ms',14)]
     y+=46
    overlaps=[e for e in pair[engine]['atomic']['jvmOverlaps']
       if e['thread']==r['thread'] and e['type']=='jdk.ClassLoad'
       and e['begin']<r['end'] and e['end']>r['begin']]
    if overlaps:
     largest=max(overlaps,key=lambda e:min(e['end'],r['end'])-max(e['begin'],r['begin']))
     cost=min(largest['end'],r['end'])-max(largest['begin'],r['begin'])
     if cost>=100_000:
      panels += [icon('jvm',x,y-16),txt(x+32,y,('同期类加载（不相加）：' if zh else 'Overlapping class load (do not add): ')+ms(cost)+' ms',14,'#b45309'),
        txt(x+32,y+21,(largest.get('loadedClass') or 'UNKNOWN').split('.')[-1],13,'#b45309')];y+=54
    y+=24
    detail += [f'## {engine} {title} — {ms(r["durationNanos"])} ms','',
      '| '+('子编号 | 工作 | 自身墙钟 ms | 资源 | 方法 |' if zh else 'Leaf | Work | Self wall ms | Resource | Method |'),
      '|---|---|---:|---|---|']
    for i,(method,cost) in enumerate(leaves,1):
     name,english,kind=entry(method)
     if r['kind']=='HANDOFF':name,english,kind='跨线程操作与交接，内部未知','Cross-thread operations / handoff, internals unknown','thread'
     detail.append(f'| {r["id"]}.{i} | {name if zh else english} | {cost/1e6:.6f} | {resources[kind][not zh]} | `{method}` |')
    detail += ['',('加总校验：' if zh else 'Sum check: ')+f'{sum(r["selfByMethod"].values())} ns = {r["durationNanos"]} ns.','']
   maxheight=max(maxheight,y)
  heading=f'{position}. '+('子步骤左右对照' if zh else 'Measured substeps side by side')
  body=[txt(30,35,heading,25,weight='bold'),txt(30,66,'诊断第 1 次；同一横轴比例；方法自身时间仍可能含 JVM / 等待 / 探针成本。' if zh else 'Diagnostic trial 1; shared bar scale; self wall may still include JVM / waits / observer cost.',16),
    txt(30,95,'每列独立分解；同名子编号不保证两引擎边界相同。完整叶子见索引。' if zh else 'Each column decomposes independently; matching child IDs do not imply equivalent boundaries. Full index linked.',15)]
  body+=panels
  (root/f'leaves-{position}.{lang}.svg').write_text(svg(body,1510,maxheight+25))
 (root/f'leaf-index.{lang}.md').write_text('\n'.join(detail).rstrip()+'\n')

# Retain every complete call, including repeats; inclusive CPU is not additive.
with (root/'complete-calls.tsv').open('w') as out:
 out.write('engine\ttrial\tthread\tmethod\tbegin_ms\tend_ms\tinclusive_ms\tself_ms\tcpu_ms\n')
 for s in data['samples']:
  if s['profile']!='diagnostic':continue
  for c in s['atomic']['calls']:
   out.write('\t'.join([s['engine'],str(s['trial']),c['thread'],c['method']]+[f'{c[k]/1e6:.6f}' if c[k]>=0 else 'UNKNOWN' for k in ('begin','end','inclusiveNanos','selfNanos','cpuNanos')])+'\n')
