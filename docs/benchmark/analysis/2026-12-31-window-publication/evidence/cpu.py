from pathlib import Path
import collections,json,sys
def classify(t,typ):
    n=t['name'].lower()
    if typ=='vmThreads':return 'compiler' if 'compiler' in n else 'vm'
    if n=='main':return 'driver'
    if t['role']:return t['role']
    if 'publication' in n or 'logmanager' in n:return 'writer'
    if 'fsmcaller' in n:return 'apply'
    if 'nodeimpl' in n:return 'dispatcher'
    if 'netty' in n or 'bolt' in n or 'aeron' in n:return 'transport'
    return 'other'
def project(g):
 out={}
 for k in g['order']:
    voters=[json.loads(f.read_bytes())for f in Path(k).glob('?/voter*.json')]
    assert len(voters)==3
    windows=[]
    for w in (0,1):
        times=collections.Counter()
        for v in voters:
            s=v['samples'][w]
            for group in ('javaThreads','vmThreads'):
                a,b=[s[t][group]for t in ('before','after')]
                for i in a.keys()&b.keys():
                    if a[i]['name']!=b[i]['name'] or a[i]['cpu']<0 or b[i]['cpu']<a[i]['cpu']:continue
                    role=classify(a[i],group)
                    if role=='other':role=classify(b[i],group)
                    times[role]+=b[i]['cpu']-a[i]['cpu']
        windows.append(dict(times))
    out[k]=windows
 return out
def costs(d,arm,win=None):
 s=collections.Counter()
 cnt=0
 for k,w in d.items():
    if k.startswith(arm+'_'):
        for j,x in enumerate(w):
            if win==None or win==j:s.update(x);cnt+=8192
 return {k:round(v/cnt/1000,2)for k,v in s.items()}
if __name__=='__main__':
 g={'order':[x.stem for x in Path('.').glob('*_[1-4][1-3].ok')]}
 d=project(g)
 for a in ['baseline','v01','jraft']:
    print(a,costs(d,a))
 Path('threads.json').write_text(json.dumps(d,sort_keys=True,indent=2)+'\n')
