from pathlib import Path
import json
from collections import Counter
def cost(group,arm,threads,resources):
    keys=[k for k in group['order'] if k.startswith(arm+'_')]
    ticks=Counter()
    for k in keys:ticks.update(threads[k][1])
    row={k:v/len(keys)/8192000 for k,v in ticks.items()}
    row['cpu']=sum(v['processCpuNanos']for k in keys for v in resources[k][1])/len(keys)/8192000
    return row
def trace_rows(arm,root):
    voters=json.loads((root/f'trace_{arm}.json').read_text())
    for i,v in enumerate(voters):
        frames=v['frames']
        totals=Counter(f[3]for f in frames)
        p,d,r,_=json.loads((root/f'ledger_{arm}.json').read_text())[i]
        n=len(frames)
        yield [i,n,totals[0],totals[32],totals[64],totals[96],sum(f[3]for f in frames)/n,sum(f[6]-f[5] for f in frames)/n/1e6,p[0],p[9],p[10]/1e6,p[2],p[11],p[3]-p[4],p[5]]
if __name__=='__main__':
 root=Path(__file__).parent
 read=lambda f:json.loads((root/f).read_bytes())
 for g in sorted(root.glob('group[1-3].json')):
    d=read(g.name)
    for arm in d['pooled']:
        print(g.name,arm,{k:round(v,2)for k,v in cost(d,arm,read("threads.json"),read("resources.json")).items()})
