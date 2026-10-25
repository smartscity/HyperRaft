#!/usr/bin/env python3
"""Single-factor variants over the original commit; never edit production files."""
import argparse
import hashlib
import json
from pathlib import Path
import shlex
import subprocess

p=argparse.ArgumentParser()
p.add_argument("--jdk",type=Path,required=True)
p.add_argument("--baseline",type=Path,required=True)
p.add_argument("--output",type=Path,required=True)
p.add_argument("--variant",choices=["workers","timeout"],required=True)
a=p.parse_args()
out=a.output.resolve();out.mkdir(parents=True,exist_ok=True)
if a.variant=="workers":
    source_path="hyperraft-server/src/main/java/io/hyperraft/server/config/ServerResources.java"
    needle='"hyperraft-" + nodeId.value(),\n                                4,'
    replacement=needle.replace("4,","5,")
    change="protocol pool parallelism 4 -> 5; no other change"
else:
    source_path="hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationSession.java"
    needle="requestTimeout = Math.max(250_000_000L, heartbeatInterval * 3);"
    replacement="requestTimeout = 3_000_000_000L;"
    change="replication request deadline 300 ms -> 3000 ms; diagnostic only, slower genuine loss detection"
original=subprocess.check_output(["git","show","b49ff261c2872b31a2fcc60cdb34f810a4c6676f:"+source_path],text=True)
assert original.count(needle)==1
modified=original.replace(needle,replacement)
source=out/Path(source_path).name;source.write_text(modified)
(out/"original.java.txt").write_text(original)
classes=out/"classes";classes.mkdir(exist_ok=True)
subprocess.run([str(a.jdk/"bin/javac"),"-cp",str(a.baseline.resolve()/"lib/*"),"-d",str(classes),str(source)],check=True)
jar=out/(a.variant+".jar")
subprocess.run([str(a.jdk/"bin/jar"),"cf",str(jar),"-C",str(classes),"."],check=True)
launcher=out/"benchmark"
launcher.write_text("#!/bin/sh\nexec "+shlex.quote(str(a.jdk/"bin/java"))+" $JAVA_OPTS "
    "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED "
    "-cp "+shlex.quote(str(jar)+":"+str(a.baseline.resolve()/"lib/*"))+" io.hyperraft.benchmark.BenchmarkMain \"$@\"\n")
launcher.chmod(0o755)
(out/"manifest.json").write_text(json.dumps({"baseCommit":"b49ff261c2872b31a2fcc60cdb34f810a4c6676f",
    "changedFile":source_path,"change":change,
    "sourceSha256":hashlib.sha256(modified.encode()).hexdigest(),
    "jarSha256":hashlib.sha256(jar.read_bytes()).hexdigest()},indent=2))
print(launcher)
