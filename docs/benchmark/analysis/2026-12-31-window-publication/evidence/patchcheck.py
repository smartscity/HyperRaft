import hashlib,json,subprocess as sp,os,tempfile
from pathlib import Path
import sys
dir=Path(sys.argv[1]).resolve()
root=dir/'evidence'
source='2317276fd8d625e54bb378627283a64212e43367'
def git(*args):return sp.check_output(['git',*args])
def sha(b):return hashlib.sha256(b).hexdigest()
inputs=json.loads((root/'inputs.json').read_bytes())
with tempfile.TemporaryDirectory() as tmp:
    os.environ['GIT_INDEX_FILE']=tmp+'/index'
    for k,arm in inputs.items():
        f=root/k/'change.patch'
        assert sha(f.read_bytes())==arm['patch']
        assert sha((root/k/'selected.cases').read_bytes())==arm['selected']
        git('read-tree',source)
        git('apply','--cached','--whitespace=error',str(f))
        paths=git('diff','--cached',source,'--name-only').decode().splitlines()
        values={Path(j).name:sha(git('show',':'+j))for j in paths}
        assert values==arm['source'],(values,arm)
        print(k,len(paths),'identical source(s)')
