from pathlib import Path
import json,sys,zipfile,hashlib,xml.etree.ElementTree as ET
root=Path(sys.argv[1])
lib=next(root.glob('hyperraft-benchmark/build/install/*/lib'))
files={}
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
for p in sorted(Path('baseline').glob('*.jar')):
    actual=p.name
    q=lib/actual
    if (Path('v02')/actual).exists():p=Path('v02')/actual
    identical=p.read_bytes()==q.read_bytes()
    with zipfile.ZipFile(p)as a,zipfile.ZipFile(q)as b:
        diff=[n for n in sorted(set(a.namelist()+b.namelist()))if n not in a.namelist()or n not in b.namelist()or a.read(n)!=b.read(n)]
        files[actual]=dict(linux=sha(p),gradle=sha(q),identical=identical,members=len(a.namelist()),diff=diff)
        if diff:print(actual,len(diff),diff[:4])
assert len(files)==60
print('identical jars:',sum(e['identical']for e in files.values()),'equal members:',sum(not e['diff']for e in files.values()))
tests=[]
for p in sorted(root.glob('hyperraft-runtime/build/test-results/test/TEST-io.hyperraft.runtime.architecture.*.xml')):
    t=ET.parse(p).getroot()
    assert all(int(t.attrib[a])==0 for a in ['failures','errors','skipped'])
    tests.extend(x.attrib['classname']+'#'+x.attrib['name']for x in t.findall('testcase'))
print('checked architecture',len(tests))
assert tests
data={'source':'2317276fd8d625e54bb378627283a64212e43367','patch':sha(Path('v02/change.patch')),'tests':tests,'jars':files,'command':'./gradlew --offline --no-daemon --max-workers=1 --console=plain -PincludeBenchmark=true :hyperraft-runtime:test --tests io.hyperraft.runtime.architecture.* :hyperraft-benchmark:installDist'}
Path('gradle.json').write_text(json.dumps(data,indent=2)+'\n')
