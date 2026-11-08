"""Reuse measured resource/leaf layouts; adapt JVM hidden-class display names only."""
import html,json,shutil,subprocess,sys,tempfile
from pathlib import Path

root=Path(sys.argv[1]).resolve();data=json.loads((root/'preload-summary.json').read_text())
repo=Path(__file__).resolve().parents[5]
renderer=repo/'docs/benchmark/analysis/2026-11-08-atomic-write/generation/figures.py'
variants={'cold-control':'A-cold','startup-default':'S-default','explicit-preload':'B-preload'}
for variant,directory in variants.items():
    subset=dict(data,source=data['sources']['control' if variant=='cold-control' else 'candidate'],
                samples=[s for s in data['samples'] if s['variant']==variant],measuredBusinessRequests=12)
    destination=root/directory;destination.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='preload-figures-') as tmp:
        staging=Path(tmp);(staging/'single-summary.json').write_text(json.dumps(subset))
        # Preserve old report sources. Hidden lambda names end in '.0x...';
        # displaying only that final segment hides the owning class from readers.
        scripts=staging/'scripts';scripts.mkdir()
        shutil.copy2(renderer,scripts/'figures.py')
        original=(renderer.parent/'leaves.py').read_text()
        needle="(largest.get('loadedClass') or 'UNKNOWN').split('.')[-1]"
        assert original.count(needle)==1
        (scripts/'leaves.py').write_text(original.replace(needle,
            "(largest.get('loadedClass') or 'UNKNOWN').split('.0x')[0].split('.')[-1]"))
        subprocess.run([sys.executable,'-B',str(scripts/'figures.py'),str(staging)],check=True)
        for p in staging.iterdir():
            if p.is_file() and p.name!='single-summary.json':shutil.copy2(p,destination/p.name)


def sample(variant,engine,profile,trial=1):
    return next(s for s in data['samples'] if (s['variant'],s['engine'],s['profile'],s['trial'])==(variant,engine,profile,trial))
def value(s,key):
    if key=='e2e':return s['e2eNanos']
    if key=='1.4':return next((r['durationNanos'] for r in s['atomic']['regions'] if r['id']=='1.4'),None)
    return s['stages'][key]
def text(x,y,t,size=16,color='#0f172a',weight='normal'):
    return f'<text x="{x}" y="{y}" font-size="{size}" fill="{color}" font-weight="{weight}">{html.escape(str(t))}</text>'
def svg(body,w,h):
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}"><rect width="100%" height="100%" fill="white"/><g font-family="Arial,PingFang SC,sans-serif">'+''.join(body)+'</g></svg>'
metrics=[('e2e','probe-free',('全程：无探针','E2E: probe-free')),
         ('e2e','diagnostic',('全程：细分探针','E2E: diagnostic')),
         ('1.4','diagnostic',('1.4：取出后至索引预留','1.4: extraction to reservation')),
         ('compute','diagnostic',('3：业务计算','3: business computation'))]
for lang in ('zh-CN','en'):
    zh=lang=='zh-CN';ix=not zh
    b=[text(30,40,'预加载与默认启动：到底省在哪里' if zh else 'Preload and default startup: where time changes',26,weight='bold'),
       text(30,72,'同一 Actions 机器，第 1 次独立样本；A 灰 = 旧冷首笔，S 蓝 = 新默认启动，B 绿 = 新代码额外预加载。' if zh else 'One Actions runner, trial 1: A gray = old cold; S blue = new default startup; B green = additional preload.',16),
       text(350,115,'HyperRaft',22,weight='bold'),text(1030,115,'JRaft',22,weight='bold')]
    for row,(key,profile,label) in enumerate(metrics):
        y=165+row*190;b.append(text(30,y,label[ix],16,weight='bold'))
        values=[value(sample(v,e,profile),key) for v in variants for e in ('HYPERRAFT','JRAFT')]
        maximum=max(x for x in values if x is not None)
        for engine,x in [('HYPERRAFT',350),('JRAFT',1030)]:
            for n,(variant,color,code) in enumerate(zip(variants,['#64748b','#2563eb','#059669'],['A','S','B'])):
                v=value(sample(variant,engine,profile),key);yy=y+n*42
                b.append(text(x-30,yy+17,code,16,weight='bold'))
                b.append(f'<rect x="{x}" y="{yy}" width="380" height="24" rx="3" fill="#f1f5f9"/>')
                if v is None:b.append(text(x+5,yy+17,'N/A',15))
                else:
                    b.append(f'<rect x="{x}" y="{yy}" width="{v/maximum*380:.2f}" height="24" rx="3" fill="{color}"/>')
                    b.append(text(x+390,yy+17,f'{v/1e6:.3f} ms',15,weight='bold'))
    b += [text(30,950,'J 的 1.4 未独立测量；它也做检查与索引分配，不能当成零。每行同一比例，不跨行相加。' if zh else 'J has no separately measured 1.4, not zero work. Each row shares a scale; rows are not additive.',16)]
    (root/f'changes.{lang}.svg').write_text(svg(b,1580,980))

metrics_out=[]
for engine in ('HYPERRAFT','JRAFT'):
    for key,profile,_ in metrics:
        for trial in (1,2,3):
            vals={v:value(sample(v,engine,profile,trial),key) for v in variants}
            metrics_out.append(dict(engine=engine,metric=key,profile=profile,trial=trial,nanos=vals))
(root/'comparison.json').write_text(json.dumps(metrics_out,indent=2)+'\n')

for lang in ('zh-CN','en'):
    zh=lang=='zh-CN'
    m=['flowchart LR']
    for code,engine in [('H','HYPERRAFT'),('J','JRAFT')]:
        default=sample('startup-default',engine,'diagnostic')
        startup=default['startup']['startupNanos']/1e6
        title=('S 默认启动' if zh else 'S default startup')+f' · {engine}'
        prepare=('组装时初始化写入处理类型<br/>账户构造时初始化计算类型' if engine=='HYPERRAFT' else '原有队列、RocksDB 初始化<br/>账户构造时初始化计算类型') if zh else ('Assembly initializes write-work types<br/>Account constructor initializes computation' if engine=='HYPERRAFT' else 'Existing queue and RocksDB initialization<br/>Account constructor initializes computation')
        ready='业务就绪；历史为空' if zh else 'Ready; empty business history'
        request=('第一笔业务请求<br/>不再首次加载上述类型' if zh else 'First business request<br/>Named types already initialized')
        m += [f'  subgraph {code}["{title}"]','    direction TB',
              f'    subgraph {code}S["main → ready: {startup:.3f} ms"]',
              '      direction TB',f'      {code}1["{prepare}"]',f'      {code}2["{ready}"]',
              f'      {code}1 --> {code}2','    end',f'    {code}3["{request}"]',
              f'    {code}2 --> {code}3','  end']
    m += ['  H ~~~ J']
    (root/f'flow.startup.{lang}.mmd').write_text('\n'.join(m)+'\n')
