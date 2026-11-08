"""Render both revisions with immutable prior layouts and current boundary labels."""
import html,json,shutil,subprocess,sys,tempfile
from pathlib import Path

root=Path(sys.argv[1]).resolve();data=json.loads((root/'delivery-summary.json').read_text())
repo=Path(__file__).resolve().parents[5]
renderer=repo/'docs/benchmark/analysis/2026-11-08-atomic-write/generation/figures.py'
variants={'previous-notification':'P-previous','detail-only':'D-detail','startup-initialized':'S-startup'}
source_keys={'previous-notification':'previous','detail-only':'detail','startup-initialized':'candidate'}
extra={
 'AccountCodec.encode':('编码字节的其余工作（共用方法）','Remaining byte encoding work (shared method)','cpu'),
 'AccountCodec.decode':('解码字节的其余工作（共用方法）','Remaining byte decoding work (shared method)','cpu'),
 'WriteApplication.applied':('结果编码与保存的其余工作','Remaining result encoding and retention','cpu'),
 'WriteApplication.published':('发布结果通知','Publish result notice','thread'),
 'WriteApplication.bytes':('复制结果字节','Copy result bytes','memory'),
 'ApplyResultNotification.publish':('交给已订阅的结果信号','Signal subscribed result owner','thread'),
 'WriteNotice.signal':('合并通知、入队并唤醒','Coalesce, enqueue and wake','thread'),
 'WriteNotice.consumed':('消费本次通知','Consume notice','thread'),
 'PendingWrites.admit':('准入方法未观测的内部工作','Unobserved work inside admission','memory'),
 'PendingWrites.drain':('消费通知与到期收条','Consume notices and expired receipts','thread'),
 'PendingWrites.finish':('移除收条并归还额度','Remove receipt and return credit','memory'),
 'WriteReceipt.outcome':('核对结果、任期与截止时间','Validate result, term and deadline','memory'),
 'WriteReceipt.subscribe':('订阅 Apply 与追加结果','Subscribe Apply and append outcomes','memory'),
 'WriteCompletionTracker.submit':('生产写入准入的其余工作','Remaining production write admission','memory'),
 'WriteCompletionTracker.deliver':('派发结果及调用方回调','Dispatch result and caller continuation','thread')}
extra.update({'ApplyCoordinator.reserveWrite': ('进入本地结果预留的其余工作', 'Remaining local result reservation entry', 'memory'), 'PendingApplyResults.reserve': ('占额度、创建结果对象、加入登记表', 'Acquire credit, create result and register', 'memory'), 'PendingApplyResults.release': ('移出结果登记表、归还额度', 'Unregister result and return credit', 'memory'), 'WriteApplication.close': ('清除结果状态并解除登记', 'Clear result state and unregister', 'memory'), 'ApplyResultNotification.close': ('取消本地通知订阅', 'Detach local notice subscription', 'memory'), 'ApplyResultNotification.subscribe': ('保存本地完成订阅', 'Retain completion subscription', 'memory'), 'WriteNotice.close': ('关闭通知并移出待处理队列', 'Close notice and remove queued reference', 'memory'), 'GroupWrites.accept': ('检查请求、调用收条工厂的其余代码', 'Remaining validation and receipt factory call', 'memory'), 'GroupWrites.receipt': ('构造结果收条与追加调用的其余代码', 'Remaining receipt construction and append call', 'memory'), 'ClientObservation.inflightReleased': ('递减客户端在途计数', 'Decrement client inflight metric', 'memory'), 'ClientObservation.inflightAccepted': ('递增客户端在途计数', 'Increment client inflight metric', 'memory'), 'ClientObservation.completed': ('记录结果次数和延迟指标', 'Record outcome count and latency', 'memory'), 'WriteReceipt.close': ('关闭结果和通知的其余代码', 'Remaining result and notice closure', 'memory'), 'WriteReceipt.delivery': ('创建捕获当前结果的交付任务', 'Create task capturing current result', 'memory'), 'WriteCompletionTracker.result': ('把写入状态映射为指标类别', 'Map write status to metric category', 'cpu'), 'FixedAccountDriver.lambda$drive$3': ('记录完成时间、创建终态对象', 'Capture completion time and terminal object', 'memory'), 'WriteReceipt.lambda$delivery$1': ('执行交付回调的其余代码', 'Remaining delivery callback execution', 'thread'), 'WriteCompletionTracker.lambda$submit$2': ('指标与服务端 Future 传递的其余代码', 'Remaining metric and server Future propagation', 'thread'), 'HyperRaftNormalLane.lambda$submit$0': ('结果解码与调用方 Future 传递的其余代码', 'Remaining decode and caller Future propagation', 'thread'), 'ClientObservation.lambda$static$0': ('计数减一并保持非负', 'Decrement count with zero floor', 'cpu'), 'ClientObservation.lambda$inflightReleased$0': ('计数减一并保持非负', 'Decrement count with zero floor', 'cpu')})
for variant,directory in variants.items():
    subset=dict(data,source=data['sources'][source_keys[variant]],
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
        source=source.replace('原子子步骤完整索引','最细观测区间完整索引')
        source=source.replace('子编号 | 工作','父区间 | 工作').replace('Leaf | Work','Parent | Work')
        source=source.replace("f'{r[\"id\"]}.{leaf_number} '", "f'{r[\"id\"]} · '")
        source=source.replace('{r["id"]}.{i} |', '{r["id"]} |')
        source=source.replace('names={', 'catalog.update('+repr(extra)+')\nnames={',1)
        if True:
            source=source.replace("'5.2':('执行完成至客户端观察到结果','Applied to client result observation'),", """'5.2':('执行标记至发布进度与通知','Apply marker to progress and notice publication'),
'5.3':('通知发布至消费开始（含唤醒）','Notice publication to consumption, including wakeup'),
'5.4':('消费通知至成功判断','Notice consumption to success decision'),
'5.5':('成功判断至开始派发','Success decision to delivery start'),
'5.6':('派发、解码至调用方完成','Delivery and decode to caller completion'),""")
        (scripts/'leaves.py').write_text(source)
        subprocess.run([sys.executable,'-B',str(scripts/'figures.py'),str(staging)],check=True)
        for p in staging.iterdir():
            if p.is_file() and p.name!='single-summary.json':shutil.copy2(p,destination/p.name)

