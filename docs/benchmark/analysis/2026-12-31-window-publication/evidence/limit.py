"""Budget calculations use full window IDs. No rejection or outlier trimming."""
from pathlib import Path
import json
from cost import cost
def envelope(g, resources, threads, arm):
    c=cost(g,arm,threads,resources)
    elapsed=0
    wall=0
    cpu=0
    ticks=0
    for key in g['order']:
        if not key.startswith(arm+'_'):continue
        n=8192
        time=n*1e9/g['individual'][key]['second']
        elapsed+=time
        for v in resources[key][1]:
            assert v['nanoTime']>=time-1
            wall+=v['nanoTime']-time
            cpu+=v['processCpuNanos']
            ticks+=1
    budget=1e6/g['pooled']['jraft']['second']
    # Per-voter clocks cover the measured interval. This deliberately charges
    # maximum possible two-core CPU to each outside interval, double-counting
    # any overlap. Allow another 20 ms per process as a sensitivity check.
    mincpu=max(0,cpu-2*wall-20_000_000*ticks)/(3*8192*1000)
    target=2*g['pooled']['jraft']['second']
    return [g['pooled'][arm]['second'],target,budget,c['cpu'],mincpu,c['peer']+c['dispatcher']+c['writer'],c['apply']+c['driver']+c['compiler'],wall/ticks/1e6,96e3/target]
if __name__=='__main__':
    e=Path(__file__).resolve().parent
    load=lambda f:json.loads((e/f).read_text())
    for f in sorted(e.glob('group*.json')):
        g=load(f.name)
        for k in g['pooled']:
            if k!='jraft':
                print(f.name,k,*[round(x,3)for x in envelope(g,load('resources.json'),load('threads.json'),k)])
