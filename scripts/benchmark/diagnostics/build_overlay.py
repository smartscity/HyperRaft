#!/usr/bin/env python3
"""Build only the corrected JRaft RPC adapter over a frozen original distribution."""
import argparse
import hashlib
import json
import subprocess
from pathlib import Path

p=argparse.ArgumentParser()
p.add_argument("--jdk",type=Path,required=True)
p.add_argument("--baseline",type=Path,required=True)
p.add_argument("--lombok",type=Path,required=True)
p.add_argument("--output",type=Path,required=True)
a=p.parse_args()
root=Path(__file__).resolve().parents[3]
source_root=root/"hyperraft-benchmark/src/main/java/io/hyperraft/benchmark"
sources=[source_root/name for name in ["JraftCounterRpc.java", "JraftBenchmarkCluster.java", "JraftBenchmarkReplica.java", "JraftBenchmarkClient.java"]]
sources.append(Path(__file__).parent/"DiagnosticMain.java")
out=a.output.resolve();out.mkdir(parents=True,exist_ok=True)
classes=out/"classes";classes.mkdir(exist_ok=True)
subprocess.run([str(a.jdk/"bin/javac"),"-cp",str(a.baseline.resolve()/"lib/*")+":"+str(a.lombok),
                "-processorpath",str(a.lombok),"-d",str(classes),*[str(p) for p in sources]],check=True)
jar=out/"async-jraft-adapter.jar"
subprocess.run([str(a.jdk/"bin/jar"),"cf",str(jar),"-C",str(classes),"."],check=True)
launcher=out/"benchmark"
# Paths are converted with shell quoting; JAVA_OPTS intentionally follows the Gradle launcher convention.
import shlex
launcher.write_text("#!/bin/sh\nexec "+shlex.quote(str(a.jdk/"bin/java"))+" $JAVA_OPTS "
    "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED "
    "-cp "+shlex.quote(str(jar)+":"+str(a.baseline.resolve()/"lib/*"))+" io.hyperraft.benchmark.DiagnosticMain \"$@\"\n")
launcher.chmod(0o755)
(out/"manifest.json").write_text(json.dumps({"baseline":str(a.baseline.resolve()),
    "sourceSha256":{str(p):hashlib.sha256(p.read_bytes()).hexdigest() for p in sources},
    "jarSha256":hashlib.sha256(jar.read_bytes()).hexdigest(),
    "behavior":"async RPC response; default single-Group configuration preserved; optional four independent native Group topologies"},indent=2))
print(launcher)
