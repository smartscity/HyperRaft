"""Leader-clock observed spans, not additional timed samples."""
from pathlib import Path
from collections import defaultdict
import json,math

def spans():
    assert __debug__
    def collect(data):
        out={}
        for k,values in data.items():
            xs=sorted(values)
            assert xs[0]>=0,(k,xs[0])
            out[k]=dict(n=len(xs),mean=sum(xs)/len(xs)/1e6,
               **{k:xs[math.ceil(q*len(xs))-1]/1e6 for k,q in (('p99',.99),('p999',.999))})
        return out
    v,=[v for v in (json.loads(p.read_text()) for p in Path('profileCurrent/T').glob('voter-*.json')) if 'writer' in v]
    data=defaultdict(list)
    races=defaultdict(int)
    for i,s in enumerate(v['samples']):
        ops=[r for r in v['writer'] if r[0]==i+1]
        adds=[r for r in ops for _ in range(r[11])]
        commits=[r for r in ops for _ in range(r[15]-r[14])]
        t=s["path"]
        rows=s["drive"]["rows"]
        assert len(t)==len(rows)==len(adds)==len(commits)==8192
        q=c=0
        for a,b,p,r in reversed(list(zip(adds,commits,t,rows,strict=True))):
            accepted,x,y,apply,req,start=p
            issue=start+r["issuedNanos"]
            end=start+r["completedNanos"]
            q=min(x,q) if x and q else x or q
            c=min(y,c) if y and c else y or c
            assert (req==r['request'] and issue<=accepted<=a[1]<=a[6]<=q<=b[5]<=b[6]<=c and b[6]<=apply and b[6]<=end),(p,a,b,q,c,end)
            races['applyStampAfterTerminal']+=int(apply>end)
            races['signalStampAfterApply']+=int(c>apply)
            for label,span in [('issueToInbox',accepted-issue),('inboxToDataSubmission',a[1]-accepted),
                ('inboxToQuorum',q-accepted),('dataForceEndToQuorum',q-a[6]),('quorumToCommitForceEnd',b[6]-q),
                ('commitForceEndToAppliedStamp',apply-b[6]),('inboxToAppliedStamp',apply-accepted),
                ('appliedStampToTerminal',end-apply),('commitForceEndToTerminal',end-b[6])]:
                if span>=0:data[label].append(span)
        for r in ops:
            kind='data' if r[11] else 'standalone'
            data[kind+'Queue'].append(r[2]-r[1])
            data[kind+'Force'].append(r[6]-r[5])
    return dict(ms=collect(data),races=dict(races))

if __name__=='__main__':
    print(json.dumps(spans(),indent=2,sort_keys=True))
