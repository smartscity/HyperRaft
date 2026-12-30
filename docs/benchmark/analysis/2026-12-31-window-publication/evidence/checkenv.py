from pathlib import Path
import json,hashlib
for p in sorted(Path().glob('group?.json')):
 g=json.loads(p.read_text())
 for k in g['order']:
    for f in Path(k).glob('?/voter*.json'):
        x=json.loads(f.read_text())
        assert all(i in x['arguments']for i in ['-Xms384m','-Xmx384m','-XX:TieredStopAtLevel=1','-XX:ActiveProcessorCount=2','-Dbenchmark.creditDepth=192'])
        assert x['settings']['replicationPolicy']['sourceDerivedDataWindow']==(2 if k[-2]=='1' else 4)
        assert x['end']==x['base']+16384 and x['history']==16896
        assert not x['diskTrace'] and 'ledger' not in x
        assert x['scenario']['appendEntries']==32
        assert x['scenario']['preload']==512 and x['scenario']['payload']==29
        assert x['samples'][1]['delta']['nanoTime']>0
 print(p.name,len(g['order']),'inputs verified')
