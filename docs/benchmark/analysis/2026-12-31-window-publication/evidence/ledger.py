from pathlib import Path
import json,rate,sys
for arm in sys.argv[1:]:
 k=('trace_' if arm=='v02' else 'ledger_')+arm
 rate.check(k+'.ok')
 voters=[json.loads(p.read_text())for p in sorted(Path(k+'/T').glob('voter-*.json'))]
 assert len(voters)==3 and all(v['history']==16896 and v['end']==v['base']+16384 for v in voters)
 voters.sort(key=lambda v:'preload'not in v)
 assert voters[0]['preload']
 rows=[v['ledger'] for v in voters]
 for i,x in enumerate(rows):
    assert len(x)==4
    print(arm,i,x[0][:12])
 d=rows[0][3]
 print('send',rows[0][1][:13],'tails', [d[i:i+6]for i in range(0,30,6)])
 Path('ledger_'+arm+'.json').write_text(json.dumps(rows,separators=(',',':'))+'\n')
