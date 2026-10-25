#!/usr/bin/env python3
"""Collect every invocation, including rejected/invalid/overloaded cases."""
import argparse
import collections
import csv
import json
import statistics
from pathlib import Path

p=argparse.ArgumentParser()
p.add_argument("runs",type=Path)
p.add_argument("--output",type=Path,required=True)
a=p.parse_args();a.output.mkdir(parents=True,exist_ok=True)
rows=[]
for invocation in sorted(a.runs.glob("*/invocation.json")):
    run=json.loads(invocation.read_text());settings=run["settings"]
    raw=list(invocation.parent.glob("raw/*/raw/*.json"))
    result=json.loads(raw[0].read_text()) if len(raw)==1 else {}
    name=invocation.parent.name
    suite=name.split("-jraft-")[0] if "-jraft-" in name else name.split("-hyperraft-")[0]
    engine="jraft" if "-jraft-" in name else "hyperraft"
    row=dict(run=name,suite=suite,engine=engine,groups=settings["groups"],inflight=settings["inflight"],
        mode=settings["mode"],target=settings["targetTps"],exit=run["exitCode"],valid=result.get("valid",False),
        reason=result.get("invalidReason"),submitted=result.get("submitted",0),success=result.get("succeeded",0),
        failed=result.get("failed",0),backpressure=result.get("backpressured",0),
        unknown=result.get("unknownOutcomes",0),missed=result.get("scheduleMisses",0),
        tps=result.get("successfulTps",0),elapsedSeconds=result.get("elapsedNanos",0)/1e9,
        p50Ms=result.get("p50Nanos",0)/1e6,p95Ms=result.get("p95Nanos",0)/1e6,
        p99Ms=result.get("p99Nanos",0)/1e6,p999Ms=result.get("p999Nanos",0)/1e6,
        maxScheduleLagMs=result.get("maxScheduleLagNanos",0)/1e6,
        raw=str(raw[0].relative_to(a.runs)) if raw else None)
    row["errorPercent"]=(row["failed"]+row["backpressure"])*100/max(1,row["submitted"])
    rows.append(row)
groups=collections.defaultdict(list)
for r in rows:
    groups[(r["suite"],r["engine"],r["groups"],r["inflight"],r["mode"],r["target"])].append(r)
summary=[]
for key,values in groups.items():
    valid=[r for r in values if r["valid"]]
    summary.append(dict(suite=key[0],engine=key[1],groups=key[2],inflight=key[3],mode=key[4],target=key[5],
        runs=len(values),validRuns=len(valid),
        medianTps=statistics.median(r["tps"] for r in valid) if valid else None,
        minTps=min((r["tps"] for r in valid),default=None),maxTps=max((r["tps"] for r in valid),default=None),
        medianP50Ms=statistics.median(r["p50Ms"] for r in valid) if valid else None,
        medianP99Ms=statistics.median(r["p99Ms"] for r in valid) if valid else None,
        errors=sum(r["failed"]+r["backpressure"] for r in values),runIds=[r["run"] for r in values]))
(a.output/"results.json").write_text(json.dumps(dict(runs=rows,summary=summary),indent=2))
with (a.output/"results.csv").open("w") as f:
    w=csv.DictWriter(f,list(rows[0]) if rows else []);w.writeheader();w.writerows(rows)
lines=["# 实测结果索引", "", "所有耗时为 ms；TPS 包含等待在途请求结束的 drain 时间。", "",
       "错误包括背压；INVALID 运行保留，不作为有效吞吐改善证据。", "",
       "| Run | TPS | P50 | P95 | P99 | P999 | 成功/提交 | 错误率 | 状态 |",
       "|---|---:|---:|---:|---:|---:|---:|---:|---|"]
for r in rows:
    lines.append(f"| {r['run']} | {r['tps']:.2f} | {r['p50Ms']:.2f} | {r['p95Ms']:.2f} | {r['p99Ms']:.2f} | {r['p999Ms']:.2f} | {r['success']}/{r['submitted']} | {r['errorPercent']:.2f}% | {'VALID' if r['valid'] else r['reason']} |")
(a.output/"results.md").write_text("\n".join(lines)+"\n")
print(f"{len(rows)} invocations retained")
