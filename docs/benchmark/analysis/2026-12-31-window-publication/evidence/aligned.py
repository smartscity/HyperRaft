import cli as np
from cli import require, Path, json
import sys, time
depth=int(sys.argv[6])
assert depth in (64,192)
np.DEPTH=depth
slots=int(sys.argv[9])
assert slots in (2,4)
np.OPTS[np.OPTS.index("-Dbenchmark.replication.requests=2")]=f"-Dbenchmark.replication.requests={slots}"
if sys.argv[10]=="on":
    np.OPTS.append("-Dhyperraft.experimental.windowPublication=true")
np.OPTS.append(f"-Dbenchmark.creditDepth={depth}")
if sys.argv[7]!="jraft":
    np.FLAGS += ("creditWindow",)
if sys.argv[7] in ("window","feedback"):
    np.FLAGS += ("pairedDispatch",)
if sys.argv[7]=="feedback":
    np.FLAGS += ("commitFeedback",)
mode=sys.argv[8]
assert mode in "bpchjfn"
if mode in ("p","h"):
    np.FLAGS+=("sendPair","compactRun")
if mode in ("f","n"):
    np.FLAGS+=("compactRun",)
if mode=="n":
    np.FLAGS+=("mediaBurst",)
if mode in ("c","h","f","n"):
    np.FLAGS+=("readyPairs",)
parent=Path(__file__).resolve().parent
def verify(cell,k,n,compilation):
    n *= 2
    voters=[json.loads((cell/f'voter-{i}.json').read_text()) for i in range(3)]
    for v in voters:
        np.verify_compilation(v["arguments"],compilation)
        require(all(x in v["arguments"] for x in np.OPTS),"jvm")
        c=v["settings"]
        require(v["scenario"]==dict(name="three-process",groups=1,payload=29,inflight=depth,requests=n//2,preload=512,arrivalRate=0,appendEntries=32),"load")
        require(c["maxEntriesSize"]==32 and c["replicationPolicy"]["sourceDerivedDataWindow"]==slots and c["replicationPolicy"]["nativeConfiguredWindow"]==slots-int(k=="J"),"policy")
        if k=="H":
            require(c["journalV2"] and c["batchWaitNanos"]==0 and all(f"-Dhyperraft.experimental.{flag}=true" in v["arguments"] for flag in np.FLAGS),"storage")
        else:
            require(c["sync"] and c["syncMeta"] and c["pipeline"] and c["applyBatch"]==32,"JRaft")
    driver,=[v for v in voters if 'preload' in v]
    require(all(v["end"]==driver["base"]+n and v["base"]==driver["base"] and v["history"]==512+n and
                v["engine"]==np.ENGINES[k] and (v["driverTerm"]>0)==(v==driver) and
                len(v["samples"])==(n+8191)//8192 for v in voters),'history')
    require(len({v['pid'] for v in voters})==3,'pid')
    np.verify_driver(driver["preload"],1,512)
    for i,s in enumerate(driver["samples"]):
        d=s["drive"]
        num=min(n-i*8192,8192)
        np.verify_driver(d,513+i*8192,num)
        rows=[]
        for v in voters:
            m=v["samples"][i]
            require(m["delta"]["nanoTime"]>=d["elapsedNanos"]>0,"clock")
            rows.append(m["delta"]["processCpuNanos"]/1e6)
        print(cell, i, round(num*1e9/d["elapsedNanos"]), driver['voter'], rows,flush=True)
np.verify=verify
popen=np.subprocess.Popen
def run(cmd,**kw):
    pos=cmd.index("-cp")+1
    cmd[pos]=str(parent/sys.argv[4])+":"+cmd[pos]
    return popen(cmd,**kw)
np.subprocess.Popen=run
for k in sys.argv[1]:
    np.execute("H" if k=="T" else k,Path.cwd()/k,parent/(sys.argv[3] if len(sys.argv)>3 else "installed"),int(sys.argv[2]),time.monotonic()+115,sys.argv[5])
