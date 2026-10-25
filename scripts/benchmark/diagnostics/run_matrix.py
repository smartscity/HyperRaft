#!/usr/bin/env python3
"""Run frozen binaries serially; retain failures and diagnostic overhead controls."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time

p = argparse.ArgumentParser()
p.add_argument("--binary", type=Path, required=True)
p.add_argument("--jdk", type=Path, required=True)
p.add_argument("--agent", type=Path, required=True)
p.add_argument("--output", type=Path, required=True)
p.add_argument("--source-commit", required=True, help="explicit source commit of the supplied binary")
p.add_argument("--suite", choices=["baseline", "trace", "adapter", "adapter-trace", "io"], required=True)
a = p.parse_args()
root = a.output.resolve()
root.mkdir(parents=True, exist_ok=True)
cases = []
failed = False
if a.suite == "baseline":
    for repeat in range(1, 4):
        for inflight in [1, 8, 32]:
            for engine in (["hyperraft", "jraft"] if repeat % 2 else ["jraft", "hyperraft"]):
                cases.append((engine, "CLOSED", 1, inflight, 0, repeat))
    for target in [2, 8, 16, 32]:
        for engine in ["hyperraft", "jraft"]:
            cases.append((engine, "OPEN", 1, 64, target, 1))
    for repeat in range(1, 3):
        cases.append(("hyperraft", "CLOSED", 4, 8, 0, repeat))
elif a.suite == "trace":
    for inflight in [1, 8, 32]:
        for engine in ["hyperraft", "jraft"]:
            cases.append((engine, "CLOSED", 1, inflight, 0, 1))
    for target in [2, 16]:
        for engine in ["hyperraft", "jraft"]:
            cases.append((engine, "OPEN", 1, 64, target, 1))
    cases.append(("hyperraft", "CLOSED", 4, 8, 0, 1))
    cases.append(("jraft", "CLOSED", 1, 1, 0, 2))
elif a.suite == "adapter":
    for repeat in range(1, 4):
        for inflight in [1, 8, 32]:
            cases.append(("jraft", "CLOSED", 1, inflight, 0, repeat))
    for repeat in range(1, 3):
        cases.append(("jraft", "CLOSED", 4, 8, 0, repeat))
elif a.suite == "adapter-trace":
    for inflight in [1, 8, 32]:
        cases.append(("jraft", "CLOSED", 1, inflight, 0, 1))
    cases.append(("jraft", "CLOSED", 4, 8, 0, 1))
else:
    for repeat in range(1, 3):
        for groups in [1, 4]:
            cases.append(("hyperraft", "CLOSED", groups, 8, 0, repeat))
for engine, mode, groups, inflight, target, repeat in cases:
    name = f"{a.suite}-{engine}-{mode.lower()}-g{groups}-i{inflight}-t{target}-r{repeat}"
    out = root / name
    if (out / "invocation.json").exists():
        raise ValueError("diagnostic output already exists; use a new output root: " + str(out))
    out.mkdir(parents=True, exist_ok=True)
    settings = dict(name=name, nodes=3, groups=groups, payloadBytes=32,
                    clients=min(inflight, 4), inflight=inflight, mode=mode,
                    targetTps=target, hotPercent=0, stripes=2, warmupSeconds=5,
                    measureSeconds=15, iterations=1, iteration=1)
    config = out / "case.properties"
    config.write_text("".join(f"{k}={v}\n" for k, v in settings.items()))
    options = "-Xms1g -Xmx1g"
    if a.suite.endswith("trace"):
        options += " --add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
        options += f" -javaagent:{a.agent.resolve()}={out / 'trace.jsonl'}"
    env = dict(os.environ, JAVA_HOME=str(a.jdk), JAVA_OPTS=options)
    command = [str(a.binary.resolve()), "case", str(config), str(out / "raw"), str(out / "data"), engine]
    started = time.time()
    with (out / "process.log").open("w") as log:
        try:
            code = subprocess.run(command, env=env, stdout=log, stderr=subprocess.STDOUT,
                                  timeout=180).returncode
        except subprocess.TimeoutExpired:
            code = 124
    (out / "invocation.json").write_text(json.dumps(dict(command=command, javaHome=str(a.jdk),
        javaOpts=options, exitCode=code, wallSeconds=time.time()-started, settings=settings,
        sourceCommit=a.source_commit,
        executableSha256=hashlib.sha256(a.binary.read_bytes()).hexdigest(),
        scriptSha256=hashlib.sha256(Path(__file__).read_bytes()).hexdigest()), indent=2))
    failed |= code != 0
    print(name, code, round(time.time()-started, 2), flush=True)
raise SystemExit(1 if failed else 0)
