from pathlib import Path
import hashlib,zipfile,json,subprocess,sys,re
root=Path(sys.argv[1])
lib=next(root.glob('hyperraft-benchmark/build/install/*/lib'))
jar='hyperraft-runtime-0.1.0.jar'
def sha(x):return hashlib.sha256(x).hexdigest()
v=Path('v02')
sources=sorted(v.glob('*.java'))
classes=Path('comparison')
classes.mkdir(exist_ok=True)
args=['javac','-J-XX:ActiveProcessorCount=1','-J-Xmx164m','--release','21','-g','-processorpath','deps/lombok-1.18.48.jar','-classpath','baseline/*:deps/*','-d','comparison',*map(str,sources)]
subprocess.run(['nice','-n','15',*args],check=True)
with zipfile.ZipFile(lib/jar)as actual,zipfile.ZipFile(v/jar)as measured:
    names=sorted(str(p.relative_to(classes))for p in classes.rglob('*.class'))
    different=[n for n in names if actual.read(n)!=(classes/n).read_bytes()]
    diff=[n for n in names if actual.read(n)!=measured.read(n)]
    print('without parameters',len(different),different[:1], 'classes',len(names))
    def code(cp):
        # retain the symbols, allow constant pool indexes to differ
        s=subprocess.check_output(['javap','-c','-p','-s','-constants','-cp',str(cp),*[n[:-6].replace('/','.')for n in names]]).decode()
        return re.sub(r'\s+',' ',re.sub(r'#\d+','#',s)).strip()
    a,b=code(lib/jar),code(v/jar)
    print('javap normalized equal:',a==b)
    if a!=b:
        i=next(i for i in range(min(len(a),len(b))) if a[i]!=b[i])
        print(a[i-40:i+80],b[i-40:i+80])
    raw=json.loads(Path('gradle.json').read_text())
    raw['bytecode']={'sources':len(sources),'classCount':len(names),'compiledWithoutParameters':args,'differentWithoutParameters':different,'javapGradle':sha(a.encode()),'javapMeasured':sha(b.encode()),'classFiles':{n:[sha(actual.read(n)),sha(measured.read(n))] for n in names}}
    Path('gradle.json').write_text(json.dumps(raw,indent=2)+'\n')
