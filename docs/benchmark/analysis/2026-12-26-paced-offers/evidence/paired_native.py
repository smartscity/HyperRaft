#!/usr/bin/env python3
"""Paired T vs JT on T binaries, C vs J on candidate binaries. Each order is literal."""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import re
import runpy
import shutil
import signal
import subprocess
import sys
import time
import zipfile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve()
ARCHIVE = Path("docs/benchmark/analysis/2026-12-13-adaptive-ack/evidence/history")
LIB = Path("hyperraft-benchmark/build/install/hyperraft-benchmark/lib")
T_HEAD = "0fb997212744ef449542e45a7d7b92f438dec0f2"
T_INPUTS = {"3536d8c3fd22e791069de7059dfc90431c3199bba815e2f05a4ce34432bc75e5": "LF",
            "9143f19fa9a419e7e75f9e960b8ad65570c0f6605a752a60394233461b8409b2": "CRLF"}
RUNNER_SHA = "3fa402af4f873883b9193e2add963be43ff2cd2016a9ab26550d655ca72cee34"
PREFIX = "-Dhyperraft.experimental."
TARGETS = ("DATA", "METADATA", "DIRECTORY")
BUDGET = 600


def check(ok, message):
    if not ok:
        raise ValueError(message)


def read(path):
    return json.loads(path.read_text())


def write(path, data):
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False, allow_nan=False) + "\n")
    tmp.replace(path)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def archived(root):
    os.chdir(root)
    script = root / ARCHIVE / "runner.py.txt"
    check(sha(script) == RUNNER_SHA, "unexpected T runner")
    return runpy.run_path(str(script)), read(root / ARCHIVE / "run.json")


def profile(original, extra):
    base = original["variants"]["after"]
    check(len(base) == 7, "T profile changed")
    keys = {flag.partition("=")[0] for flag in base}
    added = []
    for item in extra:
        check(re.fullmatch(r"hyperraft\.experimental\.[a-zA-Z][\w.]*=[a-zA-Z0-9_.+-]+", item),
              "expected -Dhyperraft.experimental.option=value")
        key = "-D" + item.partition("=")[0]
        check(key not in keys, "duplicate or T option override: " + key)
        keys.add(key)
        added.append("-D" + item)
    return {"T": base, "JT": [], "J": [], "M":base, "C": base + added}


def snapshot(root, variant, runner, original, variants):
    os.chdir(root)
    source = runner["snapshot"]()
    if variant == "T":
        check(source["head"] == T_HEAD and source["sha256"] in T_INPUTS, "T input drift")
        source["gradlewBatEol"] = T_INPUTS[source["sha256"]]
    jars, hashes = runner["inputs"](root / LIB)
    expected = original["jars"]
    check(len(hashes) == 60 and set(hashes) == set(expected), "classpath drift")
    check(all(hashes[n] == expected[n] for n in hashes if not n.startswith("hyperraft-")),
          "external dependency drift")
    runner["preflight_classes"](jars, variants)
    with zipfile.ZipFile(jars[0]) as z:
        driver = {n: hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist()
                  if re.match(r"io/hyperraft/benchmark/(FixedAccountDriver|NormalMatrixCase|MatrixScenario)(\$.*)?\.class$", n)}
    for name in ("FixedAccountDriver", "NormalMatrixCase", "MatrixScenario"):
        check("io/hyperraft/benchmark/" + name + ".class" in driver, "missing class " + name)
    return dict(source=source, jars=hashes, classpath=[p.name for p in jars], driver=driver)


def scenarios(runner, history, requests):
    spec = runner["scenario"](history)
    if requests != 1024:
        spec.update(name=f"fixed-{history}-{requests}", requests=requests)
    return spec


def order_plan(order, repeat):
    variants = [x.strip().upper() for x in order.split(",")]
    check(set(variants) <= {"T", "JT", "J", "C", "M"} and repeat >= 1, "invalid order or repeat count")
    check(len(variants) * repeat <= 48, "too many cells for 600 s budget")
    order = variants * repeat
    width = len(set(order))
    blocks = [order[i:i+width] for i in range(0, len(order), width)]
    check(all(set(block) == set(order) for block in blocks),
          "each round must contain the same variants once, e.g. T,JT,C,J,J,C,JT,T")
    return [dict(id=f"{str(i+1).zfill(2)}-{v}", variant=v, round=i // width + 1,
                 position=i % width + 1, engine="JRAFT" if v in ("J", "JT") else "HYPERRAFT",
                 binary="C" if v in ("C", "J", "M") else "T", diagnostic=False) for i,v in enumerate(order)]


def metrics(lines):
    result = {}
    for line in lines.splitlines():
        if line.startswith("hyperraft_raft_role{"):
            result["role"] = float(line.split()[-1])
        if line.startswith(("hyperraft_storage_force_by_target_duration_seconds_count{",
                            "hyperraft_storage_force_by_target_duration_seconds_sum{")):
            op = re.search('operation="([A-Z]+)"', line)[1]
            key = line.split("{")[0].split("_")[-1]
            result[(op,key)] = float(line.split()[-1])
    return result


def node_deltas(raw):
    if raw["engine"] == "JRAFT":
        return {}
    before, after = ({k: metrics(s) for k,s in raw[phase].items()}
                     for phase in ("physicalBefore", "physicalAfter"))
    check(len(before) == 3 and before.keys() == after.keys(), "node mismatch")
    leader, = [k for k,v in before.items() if v["role"] == 1]
    check([k for k,v in after.items() if v["role"] == 1] == [leader], "leader changed")
    nodes = {}
    for node, end in after.items():
        start = before[node]
        check(("DATA", "count") in end, "missing physical force statistics")
        stats = {"role": "leader" if node == leader else "followers"}
        for op in TARGETS:
            count, seconds = (end.get((op,k), 0) - start.get((op,k), 0) for k in ("count","sum"))
            check(count >= 0 and int(count) == count and seconds >= 0, "invalid force counters")
            stats[op] = dict(count=int(count), sumMs=seconds*1000,
                             meanMs=seconds*1000/count if count else None)
        nodes[node] = stats
    return nodes


def summary(records):
    samples = sorted(x for r in records for x in r["samples"])
    n = len(samples)
    elapsed = sum(r["elapsedNanos"] for r in records)
    cpu = [r["cpu"] for r in records]
    result = dict(successful=n, elapsedNanos=elapsed, tps=n*1e9/elapsed,
                  meanMs=sum(samples)/n/1e6, p99Ms=samples[math.ceil(n*.99)-1]/1e6,
                  p999Ms=samples[math.ceil(n*.999)-1]/1e6,
                  cpuMsPerRequest=sum(cpu)/n/1e6 if all(isinstance(v,int) for v in cpu) else None)
    if records[0]["nodes"]:
        for role in ("leader", "followers"):
            nodes = [node for r in records for node in r["nodes"].values() if node["role"] == role]
            result[role] = {}
            for op in TARGETS:
                count = sum(node[op]["count"] for node in nodes)
                total = sum(node[op]["sumMs"] for node in nodes)
                result[role][op] = dict(count=count, sumMs=total, meanMs=total/count if count else None)
    return result


def assess(candidate, reference):
    left = candidate["successful"] * reference["elapsedNanos"]
    right = reference["successful"] * candidate["elapsedNanos"]
    return dict(gainPct=(left/right-1)*100, thresholdTps=reference["tps"]*1.5,
                over50=2*left > 3*right)


def aggregate(cases, records):
    by_variant, by_round = {}, {}
    for case in cases:
        key = case["variant"]
        by_variant.setdefault(key, []).append(records[case["id"]])
        by_round.setdefault(case["round"], {})[key] = case["statistics"]
    pooled = {k: summary(v) for k,v in by_variant.items()}
    verdicts = {}
    for v, reference in (("T","JT"), ("M","J"), ("C","J")):
        if v in pooled and reference in pooled:
            pairs = [dict(round=idx, **assess(rows[v], rows[reference])) for idx,rows in by_round.items()]
            verdicts[v] = dict(reference=reference, pairs=pairs, pooled=assess(pooled[v], pooled[reference]),
                               allPairsOver50=all(x["over50"] for x in pairs))
    return dict(pooled=pooled, versusJ=verdicts)


def evaluate(out, runner, spec, item, ref, inputs):
    matrix, = (out / item["id"]).glob("*/matrix.json")
    binary = inputs[item["binary"]]
    valid = runner["validate_case"](matrix.parent, item, spec, ref, binary["source"]["head"], offline=True)
    raw = read(matrix)
    claims = dict(flag[len(PREFIX):].split("=", 1) for flag in item["arguments"] if flag.startswith(PREFIX))
    settings = raw["nativeSettings"]
    if raw["engine"] == "HYPERRAFT":
        check(not (claims.keys()-settings.keys()), "missing feature field")
        for name,value in settings.items():
            if isinstance(value, bool):
                check(value == (claims.get(name) == "true"), "unexpected setting " + name)
    rows = raw["driver"]["rows"]
    record = dict(samples=[r["completedNanos"]-r["issuedNanos"] for r in rows],
                  cpu=raw["resourcesDelta"]["processCpuNanos"], elapsedNanos=raw["driver"]["elapsedNanos"],
                  nodes=node_deltas(raw))
    result = dict(**valid, statistics=summary([record]), nodes=record["nodes"],
                  flagNamesWithoutNativeField=sorted(claims.keys()-settings.keys()),
                  files={str(p.relative_to(out)):sha(p) for p in (matrix, matrix.parent/"environment.json")})
    return result,record


def display(summary):
    for key,row in summary["pooled"].items():
        print(key, json.dumps(row), flush=True)
    for key,verdict in summary["versusJ"].items():
        print(key, "vs", verdict["reference"], json.dumps(verdict), flush=True)


def verify(out, runner, original):
    log = read(out/"run.json")
    check(log["status"] == "PASS" and log["runnerSha256"] == RUNNER_SHA, "incomplete or different runner")
    check(log["inputs"]["T"]["source"]["sha256"] in T_INPUTS, "baseline mismatch")
    for case in log["plan"]:
        control = case["variant"] in ("T", "JT")
        check(case["binary"] == ("T" if control else "C"), "driver and binary mismatch")
        check(case["engine"] == ("JRAFT" if case["variant"] in ("J","JT") else "HYPERRAFT"), "engine mismatch")
    check(log["variants"]["T"] == original["variants"]["after"] and log["variants"]["J"] == log["variants"]["JT"] == []
          and log["variants"]["M"] == log["variants"]["T"] and log["variants"]["C"][:7] == log["variants"]["T"], "profile drift")
    reference, records = {}, {}
    check(len(log["cases"]) == len(log["plan"]), "incomplete cases")
    for item,planned in zip(log["cases"],log["plan"]):
        check(item["status"] == "PASS" and all(item[k] == value for k,value in planned.items()), "plan mismatch")
        result,records[item["id"]] = evaluate(out, runner, log["scenario"], item, reference, log["inputs"])
        check(all(item[k] == val for k,val in result.items()), "raw evidence mismatch " + item["id"])
    report = aggregate(log["cases"],records)
    check(report == read(out/"summary.json") == log["summary"], "summary mismatch")
    display(report)
    print("Offline verification PASS", len(records), "cases", flush=True)


def main():
    started = time.monotonic()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("T", type=Path, help="historical T checkout")
    parser.add_argument("C", type=Path, help="candidate checkout")
    parser.add_argument("output", type=Path, help="fresh directory or completed run for --verify")
    parser.add_argument("--order", default="T,JT,C,J,J,C,JT,T", help="literal comma-separated order")
    parser.add_argument("--repeat", type=int, default=1, help="repeat the complete order")
    parser.add_argument("--empty", action="store_true", help="zero preload, 4096 requests")
    parser.add_argument("--history", type=int, choices=(0,4096))
    parser.add_argument("--requests", type=int, choices=(1024,4096,8192))
    parser.add_argument("-D", action="append", default=[], dest="extra", help="candidate experimental JVM property")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--preflight", action="store_true", help="inspect inputs and schedule only")
    mode.add_argument("--verify", action="store_true", help="recompute a completed run offline")
    args = parser.parse_args()
    roots = {"T":args.T.resolve(), "C":args.C.resolve()}
    output = args.output.resolve()
    for key in ("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS"):
        os.environ.pop(key, None)
    os.environ["GIT_OPTIONAL_LOCKS"] = "0"
    runner, original = archived(roots["T"])
    if args.verify:
        return verify(output, runner, original)
    check(not output.exists() and output.parent.is_dir(), "output must be fresh, with existing parent")
    check(not any(p == output or p in output.parents for p in roots.values()), "output must be outside worktrees")
    check(not args.empty or args.history in (None,0), "cannot combine --empty with a preload")
    history = 0 if args.empty or args.history == 0 else 4096
    spec = scenarios(runner, history, args.requests or (1024 if history else 4096))
    variants = profile(original,args.extra)
    plan = order_plan(args.order, args.repeat)
    java = Path(os.environ.get("JAVA_HOME",""))/"bin/java"
    check(java.is_absolute() and java.is_file(), "set JAVA_HOME to a JDK 21 root")
    native = output/"native"
    def inspect():
        sources = {v:snapshot(root,v,runner,original,variants) for v,root in roots.items()}

        return sources
    inputs = inspect()
    def flags(case):
        binary = case["binary"]
        harness = roots[binary]/LIB/inputs[binary]["classpath"][0]
        return runner["flags"](native,harness,False,variants[case["variant"]])
    for item in plan:
        item["arguments"] = [runner["safe"](x) for x in flags(item)]
        item["backend"] = runner["backend_expectation"](item["engine"],item["arguments"])
    print("scenario",spec,"order",[r["id"] for r in plan], "candidate",variants["C"], flush=True)
    for v,data in inputs.items():
        print(v, data["source"]["head"], data["source"]["sha256"],flush=True)
    if args.preflight:
        print("Preflight PASS. No JVM launched.")
        return
    output.mkdir()
    native.mkdir()
    log = dict(status="RUNNING", start=runner["now"](), budgetSeconds=BUDGET,
               scenario=spec, variants=variants, inputs=inputs, plan=plan,
               runnerSha256=RUNNER_SHA, scriptSha256=sha(HERE), cases=[])
    def save():
        write(output/"run.json", log)
    save()
    def stop(sig,frame):
        raise InterruptedError(f"signal {sig}")
    signal.signal(signal.SIGTERM,stop)
    reference,records = {},{}
    try:
        shutil.copyfile(HERE,output/"paired_native.py")
        os.chdir(roots["C"])
        runner["source_bundle"](output, inputs["C"]["source"])
        log["candidateSourcesSha256"] = sha(output/"source-changes.zip")
        for item in plan:
            label = item["id"]
            binary = item["binary"]
            root = roots[binary]
            jars = [str(root/LIB/n) for n in inputs[binary]["classpath"]]
            data = output/"data"/label
            cmd = [str(java),*flags(item),"-cp",os.pathsep.join(jars),"io.hyperraft.benchmark.NormalMatrixCase",
                   item["engine"],str(output/label),str(data),*map(str,spec.values())]
            timeout = min(150,BUDGET-3-(time.monotonic()-started))
            check(timeout>0, "total runtime budget exhausted")
            case = dict(item,status="RUNNING",started=runner["now"]())
            log["cases"].append(case)
            save()
            print("begin",label,case["started"],flush=True)
            try:
                with (output/(label+".log")).open("w") as f:
                    subprocess.run(cmd, cwd=root, stdout=f, stderr=subprocess.STDOUT, check=True, timeout=timeout)
                result, records[label] = evaluate(output,runner,spec,item,reference,inputs)
                case.update(result,status="PASS",ended=runner["now"]())
                save()
                print("PASS",label,json.dumps(case["statistics"]),flush=True)
            finally:
                if data.exists():
                    shutil.rmtree(data)
        check(inspect() == inputs and sha(HERE) == log["scriptSha256"], "source, JAR or script drift")
        check(not any(p.is_file() and p.stat().st_size for p in native.rglob("*")), "native signal output")
        report = aggregate(log["cases"],records)
        write(output/"summary.json",report)
        check(time.monotonic()-started < BUDGET,"total runtime budget exceeded")
        log.update(status="PASS", summary=report)
        display(report)
    except BaseException as error:
        if log["cases"] and log["cases"][-1]["status"] == "RUNNING":
            log["cases"][-1].update(status="FAILED",ended=runner["now"]())
        log.update(status="FAILED",error=type(error).__name__,detail=runner["safe"](str(error))[:300])
        raise
    finally:
        log.update(end=runner["now"](), wallSeconds=time.monotonic()-started)
        save()


if __name__ == "__main__":
    main()
