import math,statistics,json
from pathlib import Path
def deltas(leader,w):
 origin=w['origin']
 rows=w['drive']['rows']
 taken=[(*leader['releases'][r['request']],r['completedNanos']+origin)for r in rows]
 taken.sort(key=lambda v:v[1])
 times=[a for a,n,c in taken]
 assert times==sorted(times)
 assert [n for a,n,c in taken]==list(range(rows[0]['request'],rows[-1]['request']+1))
 observe=[a-c for a,n,c in taken]
 fill=[r['issuedNanos']+origin-a for (a,n,c),r in zip(taken,rows[192:])]
 assert min(observe)>=0 and min(fill)>=0
 return observe,fill
def stats(samples):
 s=sorted(samples)
 return [len(s),sum(s),s[math.ceil(len(s)*.99)-1],s[math.ceil(len(s)*.999)-1]]
def summary(data):
 return [stats([n for row in data for n in row[i]]) for i in (0,1)]
if __name__=='__main__':
 for g in sorted(Path().glob('group?.json')):
  j=json.loads(g.read_text())
  for arm in j['pooled']:
   s=[]
   for k in j['order']:
    if not k.startswith(arm+'_'):continue
    voters=[json.loads(p.read_bytes())for p in Path(k+'/T').glob('voter-*.json')]
    leader,=[v for v in voters if 'preload'in v]
    s.extend(deltas(leader,w) for w in leader['samples'])
   print(arm,*(tuple(round(x/1e3,1) for x in (t/n,u,z))for n,t,u,z in summary(s)))
