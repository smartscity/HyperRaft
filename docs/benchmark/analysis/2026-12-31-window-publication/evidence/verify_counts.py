from pathlib import Path
from collections import Counter
import statistics as st,json
def inspect(path):
 data=json.loads(path.read_text())
 for i,v in enumerate(data):
    frames=v['frames']
    counts=v['flights']
    assert len(counts)==(0 if i==0 and 'v02' not in path.name else 4)
    assert all(f[6]>=f[5]>0 for f in frames)
    assert all(f[1]>=f[0] and f[1]<=f[2] for f in frames)
    gaps=[b[2]-b[3]-a[2] for a,b in zip(frames,frames[1:]) if b[2]-b[3]!=a[2]]
    assert len(gaps)==2 and all(0<g<=96 for g in gaps) and sum(gaps)+sum(f[3]for f in frames)==16384
    media=json.loads((path.parent/path.name.replace('trace_', 'ledger_')).read_text())
    p,d,r,_=media[i]
    rate=Counter(f[3] for f in frames)
    n=len(frames)
    notes='dataRPC=%d partial=%d accepted=%d deferred=%d'%(d[1],d[2],d[4],d[5]) if i==0 else 'batches='+str(r[1:4])
    print(path.name,i,n,'entries',sum(f[3] for f in frames),'standalone',rate[0],'64/96',rate[64],rate[96],'mean_ms',round(st.mean(f[6]-f[5] for f in frames)/1e6,3),'idle/all',p[9],p[0],'fragments/messages',p[2],p[11],notes)
if __name__=='__main__':
 for p in sorted(Path(__file__).resolve().parent.glob('trace_*.json')):inspect(p)
