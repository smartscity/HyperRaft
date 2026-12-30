from pathlib import Path
import json,rate,sys
for arm in sys.argv[1:]:
 k='trace_'+arm
 rate.check(k+'.ok')
 voters=[json.loads(p.read_text())for p in sorted(Path(k+'/T').glob('voter-*.json'))]
 assert len(voters)==3 and all(v['history']==16896 and v['end']==v['base']+16384 for v in voters)
 voters.sort(key=lambda v:'preload'not in v)
 assert voters[0]['preload']
 rows=[dict(frames=[a for a in v['diskTrace'] if a[-1]==1],flights=v['ledger' if arm=='v02' else 'flights']) for v in voters]
 Path(k+'.json').write_text(json.dumps(rows,separators=(',',':'))+'\n')
