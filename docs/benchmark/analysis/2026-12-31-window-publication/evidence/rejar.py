from pathlib import Path
import sys,zipfile,re
v=Path(sys.argv[1])
mods=set(re.findall('^--- a/(hyperraft-[^/]+)/', (v/'change.patch').read_text(),re.M))
files={str(p.relative_to(v/'classes')):p for p in (v/'classes').rglob('*.class')}
touched=set()
for mod in mods:
 name=mod+'-0.1.0.jar'
 with zipfile.ZipFile(Path('baseline')/name) as z, zipfile.ZipFile(v/name,'w') as out:
    for item in z.infolist():
        n=item.filename
        raw=z.read(n)
        if n in files:
            touched.add(n)
            raw=files[n].read_bytes()
        out.writestr(item,raw)
    for extra in sorted(set(files)-set(z.namelist())):
        if ('$' in extra and extra.split('$')[0]+'.class' in z.namelist()) or (mod=='hyperraft-runtime' and extra=='io/hyperraft/runtime/replica/CatchupRead.class'):
            out.writestr(extra,files[extra].read_bytes())
            touched.add(extra)
assert set(files)==touched,(set(files)-touched)
print(v,mods,len(files))
