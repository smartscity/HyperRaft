"""Render both revisions with immutable prior layouts and current boundary labels."""
import html,json,shutil,subprocess,sys,tempfile
from pathlib import Path

root=Path(sys.argv[1]).resolve();data=json.loads((root/'notification-summary.json').read_text())
repo=Path(__file__).resolve().parents[5]
renderer=repo/'docs/benchmark/analysis/2026-11-08-atomic-write/generation/figures.py'
variants={'polling-baseline':'P-polling','apply-notification':'N-notification'}
extra={
 'AccountCodec.encode':('编码字节的其余工作（共用方法）','Remaining byte encoding work (shared method)','cpu'),
 'AccountCodec.decode':('解码字节的其余工作（共用方法）','Remaining byte decoding work (shared method)','cpu'),
 'WriteApplication.applied':('结果编码与保存的其余工作','Remaining result encoding and retention','cpu'),
 'WriteApplication.published':('发布结果通知','Publish result notice','thread'),
 'WriteApplication.bytes':('复制结果字节','Copy result bytes','memory'),
 'ApplyResultNotification.publish':('交给已订阅的结果信号','Signal subscribed result owner','thread'),
 'WriteNotice.signal':('合并通知、入队并唤醒','Coalesce, enqueue and wake','thread'),
 'WriteNotice.consumed':('消费本次通知','Consume notice','thread'),
 'PendingWrites.admit':('保留收条与截止时间','Retain receipt and deadline','memory'),
 'PendingWrites.drain':('消费通知与到期收条','Consume notices and expired receipts','thread'),
 'PendingWrites.finish':('移除收条并归还额度','Remove receipt and return credit','memory'),
 'WriteReceipt.outcome':('核对结果、任期与截止时间','Validate result, term and deadline','memory'),
 'WriteReceipt.subscribe':('订阅 Apply 与追加结果','Subscribe Apply and append outcomes','memory'),
 'WriteCompletionTracker.submit':('生产写入准入的其余工作','Remaining production write admission','memory'),
 'WriteCompletionTracker.deliver':('派发结果及调用方回调','Dispatch result and caller continuation','thread')}
for variant,directory in variants.items():
    subset=dict(data,source=data['sources']['control' if variant=='polling-baseline' else 'candidate'],
                samples=[s for s in data['samples'] if s['variant']==variant],measuredBusinessRequests=12)
    destination=root/directory;destination.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='notification-figures-') as tmp:
        staging=Path(tmp);(staging/'single-summary.json').write_text(json.dumps(subset))
        scripts=staging/'scripts';scripts.mkdir()
        layout=renderer.read_text().replace("maxend=max(s['e2eNanos'] for s in (H,J))",
            "maxend=max([s['e2eNanos'] for s in (H,J)]+[f['end'] for s in (H,J) for f in s['followers'].values()])")
        (scripts/'figures.py').write_text(layout)
        source=(renderer.parent/'leaves.py').read_text().replace(
            "(largest.get('loadedClass') or 'UNKNOWN').split('.')[-1]",
            "(largest.get('loadedClass') or 'UNKNOWN').split('.0x')[0].split('.')[-1]")
        source=source.replace('names={', 'catalog.update('+repr(extra)+')\nnames={',1)
        if variant=='apply-notification':
            source=source.replace("'5.2':('执行完成至客户端观察到结果','Applied to client result observation'),", """'5.2':('执行标记至发布进度与通知','Apply marker to progress and notice publication'),
'5.3':('通知发布至消费开始（含唤醒）','Notice publication to consumption, including wakeup'),
'5.4':('消费通知至成功判断','Notice consumption to success decision'),
'5.5':('成功判断至开始派发','Success decision to delivery start'),
'5.6':('派发、解码至调用方完成','Delivery and decode to caller completion'),""")
        (scripts/'leaves.py').write_text(source)
        subprocess.run([sys.executable,'-B',str(scripts/'figures.py'),str(staging)],check=True)
        for p in staging.iterdir():
            if p.is_file() and p.name!='single-summary.json':shutil.copy2(p,destination/p.name)

keys=['admission','consensus_apply','compute','install','delivery','storage_queue','storage_io','replication','commit_ready','commit_queue','commit_io','apply_dispatch']
names=[('准入 / 内存与调度','Admission / memory and scheduling'),('接纳至业务 Apply','Accepted to business Apply'),('业务计算','Business computation'),('状态安装','State installation'),('结果交付','Result delivery'),('日志任务准备与排队','Log work preparation / queue'),('Leader 日志落盘','Leader log persistence'),('网络往返 / Follower 落盘','Network RTT / follower persistence'),('接纳至提交派发','Accepted to commit dispatch'),('提交任务排队','Commit task queue'),('提交位置落盘','Commit position persistence'),('提交派发至业务 Apply','Commit dispatch to business Apply')]
def mean(v,e,k,p='diagnostic'):
    vals=[s['e2eNanos'] if k=='e2e' else s['stages'].get(k) for s in data['samples']
          if s['variant']==v and s['engine']==e and s['profile']==p]
    return None if any(x is None for x in vals) else sum(vals)/len(vals)
def text(x,y,t,size=15,weight='normal'):
    return f'<text x="{x}" y="{y}" font-size="{size}" fill="#0f172a" font-weight="{weight}">{html.escape(str(t))}</text>'
for lang in ('zh-CN','en'):
    zh=lang=='zh-CN';b=[text(25,38,'通知改造：全程与 12 个位置' if zh else 'Apply notification: E2E and twelve positions',25,'bold'),
        text(25,67,'三次独立首笔的均值；P 灰 = 旧版本，N 绿 = 新版本；JRaft 两版本保持相同算法。' if zh else 'Means of three first writes; P gray = old revision, N green = new revision; JRaft algorithm unchanged.'),
        text(410,108,'HyperRaft',23,'bold'),text(1035,108,'JRaft 1.4.1',23,'bold')]
    metrics=[('e2e','probe-free',('无探针全程','Probe-free E2E'))]+[(k,'diagnostic',(str(i+1)+'. '+n[0],str(i+1)+'. '+n[1])) for i,(k,n) in enumerate(zip(keys,names))]
    for row,(k,profile,label) in enumerate(metrics):
        y=145+row*89;b.append(text(25,y+20,label[not zh],14,'bold'))
        vals=[mean(v,e,k,profile) for v in variants for e in ('HYPERRAFT','JRAFT')]
        scale=max(x for x in vals if x is not None)
        for engine,x in [('HYPERRAFT',410),('JRAFT',1035)]:
            for n,(v,color,code) in enumerate(zip(variants,['#64748b','#059669'],['P','N'])):
                value=mean(v,engine,k,profile);yy=y+n*32;b.append(text(x-23,yy+17,code))
                b.append(f'<rect x="{x}" y="{yy}" width="370" height="23" fill="#f1f5f9"/>')
                if value is not None:
                    b.append(f'<rect x="{x}" y="{yy}" width="{max(1,value/scale*370):.2f}" height="23" fill="{color}"/>')
                b.append(text(x+380,yy+17,'N/A' if value is None else f'{value/1e6:.3f} ms',15,'bold'))
    b.append(text(25,1330,'每行共用比例；各行重叠不能相加。P99、P99.9、吞吐容量未测量。' if zh else 'One scale per row; overlapping rows are not additive. P99, P99.9 and capacity are not measured.'))
    svg='<svg xmlns="http://www.w3.org/2000/svg" width="1580" height="1360" viewBox="0 0 1580 1360"><rect width="100%" height="100%" fill="white"/><g font-family="Arial,PingFang SC,sans-serif">'+''.join(b)+'</g></svg>'
    (root/f'comparison.{lang}.svg').write_text(svg)
    m=['flowchart LR']
    for code,variant,engine,title in [('P','polling-baseline','HYPERRAFT','HyperRaft P'),
                                       ('N','apply-notification','HYPERRAFT','HyperRaft N'),
                                       ('J','apply-notification','JRAFT','JRaft')]:
        samples=[s for s in data['samples'] if s['variant']==variant and s['engine']==engine
                    and s['profile']=='diagnostic']
        parts={r['id']:sum(next(x['durationNanos'] for x in s['atomic']['regions'] if x['id']==r['id'])
                          for s in samples)/len(samples)
               for r in samples[0]['atomic']['regions'] if r['id'].startswith('5.')}
        if code=='P':
            labels=[('5.1',('安装结束至 Apply 标记','Installation end to Apply marker')),
                    ('5.2',('轮询、回执查询、编码、解码','Polling, receipt lookup, encoding and decoding'))]
        elif code=='N':
            labels=[('5.1',('结果编码及 Apply 收尾','Result encoding and Apply return')),
                    ('5.2',('发布 appliedIndex 和通知','Publish appliedIndex and notice')),
                    ('5.3',('通知交接与唤醒','Notice handoff and wakeup')),
                    ('5.4',('核对任期、期限、成功条件','Check term, deadline and success boundary')),
                    ('5.5',('取结果、释放收条、开始派发','Take bytes, release receipt, begin delivery')),
                    ('5.6',('结果解码与调用方完成','Decode result and complete caller Future'))]
        else:
            labels=[('5.1',('安装后：编码、状态机回调、解码','After installation: encode, FSM callback and decode'))]
        total=sum(s['stages']['delivery'] for s in samples)/len(samples)/1e6
        population='均值' if zh else 'mean'
        m += [f'  subgraph {code}["{title} · {population} {total:.3f} ms (n=3)"]','    direction TB']
        for i,(key,label) in enumerate(labels):
            m.append(f'    {code}{i}["{key}. {label[not zh]}<br/>{parts[key]/1e6:.3f} ms"]')
        if len(labels)>1:m.append('    '+' --> '.join(code+str(i) for i in range(len(labels))))
        m.append('  end')
    m += ['  P ~~~ N','  N ~~~ J']
    (root/f'flow.delivery.{lang}.mmd').write_text('\n'.join(m)+'\n')
