import os,sys,difflib
from pathlib import Path
ROOT=Path(sys.argv[1])
storage='hyperraft-storage/src/main/java/io/hyperraft/storage/log/'
runtime='hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/'
def read(name):
 return (ROOT/name).read_text()
def put(i,edits,cases):
 v=Path(f'v{i:02}')
 v.mkdir(exist_ok=True)
 assert not (v/'input.sha256').exists()
 patch=[]
 for name,code in edits.items():
    old=read(name)
    assert old!=code and code.endswith('\n')
    (v/Path(name).name).write_text(code)
    patch.extend(difflib.unified_diff(old.splitlines(True),code.splitlines(True),fromfile='a/'+name,tofile='b/'+name))
 (v/'change.patch').write_text(''.join(patch))
 (v/'selected.cases').write_text(''.join('io.hyperraft.'+s+'\n' for s in cases))
def suite(prefix,words):
 return [prefix+t+'Test'for t in words.split()]
def st(words):return suite('storage.log.',words)
def rt(words):return suite('runtime.replica.',words)
def rep(txt,old,new):
 assert txt.count(old)==1,old
 return txt.replace(old,new)
