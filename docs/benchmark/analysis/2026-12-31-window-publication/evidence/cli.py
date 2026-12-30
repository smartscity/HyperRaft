"""Finite one-host, three-process account comparison. See Continuous-Write-Pipeline."""
import argparse
import contextlib
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import time

DEPTH = 64
FLAGS = ("journalV2", "orderedWrites", "writePipeline", "adaptiveAck",
         "efficientDispatch", "followerCoalescing", "batchPolicy", "pacedOffers", "applyWakeup",
         "coordinatedWrites")
ENGINES = {"H": "HYPERRAFT", "J": "JRAFT"}
OPTS = ["-Xms384m", "-Xmx384m", "-XX:ActiveProcessorCount=2",
        "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED",
        "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
        "-Dhyperraft.benchmark.accountHistory=SHARED", "-Dbenchmark.replication.requests=2",
        "-Dbenchmark.alignJraft=true", "-Dbenchmark.append.entries=32",
        "-Dbenchmark.replication.windowAlignment=EFFECTIVE_V1"]


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def write(path, value):
    path.write_text(json.dumps(value, indent=2, sort_keys=True) + "\n")


def endpoints(engine):
    kind = socket.SOCK_DGRAM if engine == "H" else socket.SOCK_STREAM
    with contextlib.ExitStack() as stack:
        sockets = [stack.enter_context(socket.socket(socket.AF_INET, kind)) for _ in range(3)]
        for port in sockets:
            port.bind(("127.0.0.1", 0))
        return [port.getsockname()[1] for port in sockets]


def verify_driver(driver, first, count):
    require(driver["pendingHighWater"] == min(DEPTH, count) and len(driver["rows"]) == count
            and driver["issuedPerGroup"] == {"group-1": count}, "depth or history mismatch")
    last = 0
    for i, row in enumerate(driver["rows"]):
        require(row["request"] == first + i and row["intent"] == i and row["group"] == "group-1"
                and row["outcome"] == "SUCCESS" and not row["failure"]
                and last <= row["issuedNanos"] == row["scheduledNanos"] <= row["completedNanos"]
                <= driver["elapsedNanos"], "invalid intent, timing or receipt")
        last = row["issuedNanos"]


COMPILATION = {"default": (), "c1": ("-XX:TieredStopAtLevel=1",)}


def verify_compilation(arguments, profile):
    """Reject a different compilation policy on any voter of either engine."""
    actual = tuple(arg for arg in arguments if arg.startswith("-XX:TieredStopAtLevel=")
                   or arg in ("-XX:-TieredCompilation", "-Xint", "-Xcomp", "-XX:-UseCompiler"))
    require(actual == COMPILATION[profile], "unexpected compilation policy")


def verify(cell, engine, count, compilation="default"):
    voters = [json.loads((cell / f"voter-{n}.json").read_text()) for n in range(3)]
    require(len({v["pid"] for v in voters}) == 3 and len({v["jdk"] for v in voters}) == 1,
            "separate voters and matching JDKs required")
    expected = dict(name="three-process", groups=1, payload=29, inflight=64,
                    requests=count, preload=512, arrivalRate=0, appendEntries=32)
    for i, v in enumerate(voters):
        require(v["engine"] == ENGINES[engine] and v["voter"] == i and v["scenario"] == expected
                and v["ports"] == voters[0]["ports"] and len(set(v["ports"])) == 3,
                "topology mismatch")
        require(v["base"] == voters[0]["base"] and v["base"] >= 512
                and v["end"] == v["base"] + count and v["history"] == 512 + count,
                "committed or applied prefix mismatch")
        verify_compilation(v["arguments"], compilation)
        config = v["settings"]
        policy = config["replicationPolicy"]
        require(policy["mode"] == "EFFECTIVE_V1" and policy["sourceDerivedDataWindow"] == 2
                and config["maxEntriesSize"] == 32 and all(opt in v["arguments"] for opt in OPTS),
                "window, JVM or batch settings mismatch")
        if engine == "H":
            require(config["journalV2"] and config["batchWaitNanos"] == 0
                    and all(f"-Dhyperraft.experimental.{flag}=true" in v["arguments"] for flag in FLAGS),
                    "HyperRaft settings mismatch")
        else:
            require(config["sync"] and config["syncMeta"] and config["pipeline"]
                    and config["applyBatch"] == 32, "JRaft settings mismatch")
        require((v["driverTerm"] > 0) == ("driver" in v), "driver authority mismatch")
        for key in ("nanoTime", "processCpuNanos", "allocatedBytes", "gcMillis"):
            require(v["resourcesAfter"][key] - v["resourcesBefore"][key]
                    == v["resourcesDelta"][key] >= 0, "invalid resource interval")
    leader, = [v for v in voters if "driver" in v]
    verify_driver(leader["preload"], 1, 512)
    driver = leader["driver"]
    verify_driver(driver, 513, count)
    elapsed = driver["elapsedNanos"]
    require(0 < elapsed <= min(v["resourcesDelta"]["nanoTime"] for v in voters), "resource window too short")
    return dict(engine=engine, leader=leader["voter"], elapsed=elapsed, count=count, tps=count * 1e9 / elapsed,
                cpuMs=[v["resourcesDelta"]["processCpuNanos"] / 1e6 for v in voters],
                gcMs=[v["resourcesDelta"]["gcMillis"] for v in voters],
                allocated=[v["resourcesDelta"]["allocatedBytes"] for v in voters],
                windowMs=[v["resourcesDelta"]["nanoTime"] / 1e6 for v in voters],
                latency=[r["completedNanos"] - r["issuedNanos"] for r in driver["rows"]])


def summary(cases):
    ns = sorted(t for case in cases for t in case["latency"])
    n = len(ns)
    require(n == sum(case["count"] for case in cases) and n > 0, "missing samples")
    return dict(n=n, tps=n * 1e9 / sum(case["elapsed"] for case in cases),
                mean=sum(ns) / n / 1e6, cpu=sum(sum(case["cpuMs"]) for case in cases) / n,
                **{k: ns[math.ceil(q * n) - 1] / 1e6
                   for k, q in [("p50", .5), ("p95", .95), ("p99", .99), ("p999", .999)]})


def stop(children):
    for child in children:
        if child.poll() is None:
            child.terminate()
    for child in children:
        try:
            child.wait(timeout=3)
        except subprocess.TimeoutExpired:
            child.kill()
            child.wait()


def execute(engine, cell, jars, count, deadline, compilation="default"):
    """Keep all three owned children attached until exit, including on startup failure."""
    cell.mkdir()
    ports = endpoints(engine)
    children = []
    with tempfile.TemporaryDirectory(dir=cell) as tmp, contextlib.ExitStack() as logs:
        work = Path(tmp)
        try:
            for i in range(3):
                data = work / f"native-{i}"
                data.mkdir()
                log = logs.enter_context((cell / f"voter-{i}.log").open("wb"))
                options = [*OPTS, *COMPILATION[compilation], f"-Djava.io.tmpdir={data}", f"-Duser.home={data}"]
                if engine == "H":
                    options.extend(f"-Dhyperraft.experimental.{key}=true" for key in FLAGS)
                cmd = ["java", *options, "-cp", str(jars / "*"), "io.hyperraft.benchmark.NormalProcessCase",
                       ENGINES[engine], str(work), str(i), str(count), *map(str, ports)]
                children.append(subprocess.Popen(cmd, cwd=data, stdout=log, stderr=subprocess.STDOUT))
            while True:
                codes = [p.poll() for p in children]
                require(all(code in (None, 0) for code in codes), f"voter failed {codes}")
                if None not in codes:
                    break
                require(time.monotonic() < deadline, "voter timeout")
                time.sleep(.05)
        finally:
            stop(children)
            for result in work.glob("voter-*.json"):
                shutil.copyfile(result, cell / result.name)
            write(cell / "status.json", dict(exitCodes=[p.returncode for p in children], ports=ports))
    return verify(cell, engine, count, compilation)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("jars", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--check", action="store_true", help="verify both engines with a short fixture")
    parser.add_argument("--compilation", choices=tuple(COMPILATION), default="default",
                        help="use the same JVM compilation policy on all voters of both engines")
    args = parser.parse_args()
    require(not any(os.getenv(k) for k in ("_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS")),
            "unexpected JVM options")
    jars = args.jars.resolve()
    require(len(list(jars.glob("hyperraft-benchmark-*.jar"))) == 1
            and (jars / "jraft-core-1.4.1.jar").is_file(), "expected installed benchmark lib")
    out = args.output.resolve()
    out.mkdir(parents=True)
    count, order = (128, ["HJ"]) if args.check else (7168, ["HJ", "JH", "JH", "HJ"])
    plan = dict(scope="three JVMs on shared loopback, leader-local driver", order=order, requests=count,
                compilation=args.compilation,
                jars={p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(jars.glob("*.jar"))})
    write(out / "plan.json", plan)
    deadline = time.monotonic() + 560
    records = {}
    for i, pair in enumerate(order, 1):
        for engine in pair:
            name = f"{i}-{engine}"
            require(shutil.disk_usage(out).free > 2 * 1024**3 and time.monotonic() < deadline,
                    "insufficient disk or time")
            case = execute(engine, out / name, jars, count, min(deadline, time.monotonic() + 120),
                                    args.compilation)
            records[name] = case
            print(name, "verified", count, flush=True)
    write(out / "summary.json", {
        k: summary([c for c in records.values() if c["engine"] == k]) for k in ENGINES
    })


if __name__ == "__main__":
    main()
