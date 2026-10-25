#!/usr/bin/env python3
"""Reconstruct actual request timelines; never concatenate marginal percentiles."""
import argparse
import base64
import bisect
import collections
import csv
import json
import math
import re
from pathlib import Path


def percentile(values, p):
    values = sorted(values)
    return values[max(0, math.ceil(len(values) * p / 100) - 1)] if values else None


def stats(values):
    return {"n": len(values), "mean": sum(values) / len(values) if values else None,
            **{f"p{p}": percentile(values, p) for p in (50, 95, 99, 99.9)},
            "max": max(values) if values else None}


def number(pattern, text, default=None):
    match = re.search(pattern, text)
    return int(match[1]) if match else default


def identity(event):
    return event["data"].split(" ", 1)[0]


class Recording:
    def __init__(self, path):
        lines = [json.loads(line) for line in path.open()]
        self.meta = lines[0]
        self.events = [e for e in lines[1:] if e["end"] >= e["start"] > 0]
        self.by_id = {e["id"]: e for e in self.events}
        self.methods = collections.defaultdict(list)
        self.children = collections.defaultdict(list)
        self.threads = collections.defaultdict(list)
        for event in self.events:
            self.methods[".".join(event["method"].split(".")[-2:])].append(event)
            self.children[event["parent"]].append(event)
            self.threads[event["thread"]].append(event)
        for values in self.methods.values():
            values.sort(key=lambda e: e["start"])
        for values in self.threads.values():
            values.sort(key=lambda e: e["start"])
        self.thread_starts = {k:[e["start"] for e in v] for k,v in self.threads.items()}
        self.window = next(e for e in self.get("BenchmarkRunner.drive") if e["data"].endswith("|true]"))
        self.clients = sorted([e for e in self.events if e["method"] == "CLIENT_TOTAL"
                               and self.window["start"] <= e["start"] <= self.window["end"]], key=lambda e: e["start"])
        self.nodes = {}
        for event in self.get("FileChannelImpl.force"):
            match = re.search(r"/storage/([^/]+)/([^/ ]+)", event["data"])
            if not match:
                continue
            node = base64.urlsafe_b64decode(match[1] + "===").decode()
            for ancestor in self.ancestors(event):
                if ".FileLogStorage." in ancestor["method"]:
                    self.nodes[identity(ancestor)] = node

    def get(self, name):
        return self.methods.get(name, [])

    def ancestors(self, event):
        while event.get("parent") in self.by_id:
            event = self.by_id[event["parent"]]
            yield event

    def descendant(self, event, suffix):
        found = []
        pending = list(self.children[event["id"]])
        while pending:
            child = pending.pop()
            if child["method"].endswith(suffix):
                found.append(child)
            pending.extend(self.children[child["id"]])
        return found

    def matching(self, suffix, request):
        pattern = re.compile(r"request=" + str(request) + r"(?!\d)")
        return [e for e in self.get(suffix) if pattern.search(e["data"])]

    def trace(self, client, engine):
        request = client["request"]
        result = {"request": request, "start": client["start"], "end": client["end"],
                  "latencyMs": (client["end"] - client["start"]) / 1e6,
                  "outcome": client["result"], "segments": [], "details": []}
        roots = [self.by_id.get(client["parent"])]
        schedule = next((a for e in roots if e for a in self.ancestors(e)
                         if a["method"].endswith("BenchmarkRunner.send")), None)
        if schedule:
            planned = number(r"\|(\d+)\|(?:true|false)\]$", schedule["data"])
            if planned:
                result.update(planned=planned, scheduleLagMs=(client["start"]-planned)/1e6,
                              perceivedMs=(client["end"]-planned)/1e6)
        if client["result"].startswith("ERROR"):
            return result
        try:
            if engine == "hyperraft":
                self.hyperraft(client, result)
            else:
                self.jraft(client, result)
            result["coveredMs"] = sum(s["durationMs"] for s in result["segments"])
            result["partitionResidualMs"] = result["latencyMs"] - result["coveredMs"]
        except (IndexError, StopIteration, TypeError, KeyError, ValueError) as error:
            result["unresolved"] = str(type(error).__name__) + ": " + str(error)
        return result

    def partition(self, result, points):
        last = result["start"]
        for name, end, kind in points:
            if end < last:
                raise ValueError(f"nonmonotonic boundary: {name}")
            result["segments"].append(dict(name=name, start=last, end=end,
                durationMs=(end-last)/1e6, kind=kind))
            last = end

    def detail(self, result, event, label, lane):
        result["details"].append(dict(name=label, lane=lane, start=event["start"], end=event["end"],
            durationMs=(event["end"]-event["start"])/1e6, eventId=event["id"], thread=event["thread"],
            data=event["data"], method=event["method"]))

    def storage_details(self, result, storage, lane):
        events = self.threads[storage["thread"]]
        times = self.thread_starts[storage["thread"]]
        first = bisect.bisect_left(times,storage["start"])
        last = bisect.bisect_right(times,storage["end"])
        descendants = [e for e in events[first:last] if e["end"] <= storage["end"]]
        for event in descendants:
            suffix = event["method"].rsplit(".", 1)[-1]
            if "FileChannelImpl" in event["method"] or event["method"].endswith("Files.move"):
                path = re.search(r";path=(.*?) args=", event["data"])
                path = path[1] if path else ""
                target = "metadata" if "log.meta" in path else "data" if "/segments/" in path else "directory/other"
                self.detail(result, event, target + ":" + suffix, lane)

    def hyperraft(self, client, result):
        request = client["request"]
        ingress = self.matching("GroupWrites.accept", request)[0]
        inbox = self.matching("ReplicaInbox.append", request)[0]
        append = self.matching("LeaderAppendFlow.append", request)[0]
        stored = next(e for e in self.matching("FileLogStorage.append", request) if "args=[count=" in e["data"])
        leader_log = identity(stored)
        leader = self.nodes[leader_log]
        index = number(r"entry=(\d+)", stored["data"])
        result.update(index=index, leader=leader)
        callback = self.matching("LeaderAppendFlow.lambda$append$1", request)[0]
        submit = min(self.descendant(append, "ReplicaStorage.submit"), key=lambda e:e["start"])
        sends = self.matching("ReplicaPeerChannel.replicate", request)
        send = next(e for e in sends if e["start"] >= stored["end"])
        commit = next(e for e in self.get("FileLogStorage.commit") if identity(e) == leader_log
                      and e["start"] >= stored["end"] and number(r"args=\[(\d+)\]",e["data"],-1) >= index)
        commit_submit = max((e for e in self.get("ReplicaStorage.submit") if e["thread"] == append["thread"]
                             and identity(e) == identity(submit)
                             and e["start"] < commit["start"]),key=lambda e:e["start"])
        ack = next(a for a in self.ancestors(commit_submit) if a["method"].endswith("LeaderReplicationFlow.onResult"))
        peer = re.search(r"peer=NodeId\[value=(.*?)\]", ack["data"])[1]
        rpc = number(r"rpc=(\d+)", ack["data"])
        critical_send = next(e for e in sends if f"|{rpc}|" in e["data"])
        ack_arrivals = [e for e in self.get("ReplicaInbox.receive") if f"rpc={rpc};" in e["data"]
                        and f"source=NodeId[value={peer}]" in e["data"] and "type=REPLICATION_RESULT" in e["data"]
                        and re.search(r"group=GroupId\[value=([^\]]+)\]", ingress["data"])[0] in e["data"]]
        ack_arrival = next(e for e in ack_arrivals if critical_send["start"] < e["start"] <= ack["start"])
        applied = self.matching("WriteApplication.applied", request)[0]
        apply = next(a for a in self.ancestors(applied) if a["method"].endswith("ApplyGroup.apply"))
        result.update(criticalPeer=peer, criticalRpc=rpc,
                      replicationRttMs=(ack_arrival["start"]-critical_send["start"])/1e6,
                      ackQueueMs=(ack["start"]-ack_arrival["start"])/1e6,
                      libraryToApplyMs=(applied["end"]-inbox["start"])/1e6)
        self.partition(result, [
            ("Client / RPC to Leader admission", ingress["start"], "mixed"),
            ("Admission and result-slot reservation", inbox["end"], "work"),
            ("Replica inbox wait", append["start"], "wait"),
            ("Index allocation / storage submission", submit["start"], "work"),
            ("Storage executor handoff", stored["start"], "mixed"),
            ("Leader append + durable metadata", stored["end"], "io"),
            ("IO completion dispatch wait", callback["start"], "wait"),
            ("Replication read / schedule", send["start"], "mixed"),
            ("Replication until critical ACK arrival", ack_arrival["start"], "mixed"),
            ("ACK inbox wait", ack["start"], "wait"),
            ("Quorum processing / commit IO handoff", commit["start"], "mixed"),
            ("Leader commit metadata persistence", commit["end"], "io"),
            ("Commit callback / apply queue / log read", apply["start"], "mixed"),
            ("Leader state-machine apply + result", applied["end"], "work"),
            ("Response queue / RPC / client completion", client["end"], "mixed")])
        self.storage_details(result, stored, "Leader append")
        self.storage_details(result, commit, "Leader commit")
        for follower_io in self.matching("FileLogStorage.replaceSuffix", request):
            follower = self.nodes.get(identity(follower_io), "unknown")
            self.detail(result, follower_io, "Follower storage", follower)
            self.storage_details(result, follower_io, follower)
        for event, label in [(critical_send,"Critical replication send"),(ack_arrival,"Critical ACK enqueued"),
                             (ack,"Critical ACK processed"),(apply,"Leader apply")]:
            self.detail(result,event,label,"Leader")

    def jraft(self, client, result):
        request = client["request"]
        ingress = self.matching("JraftCounterRpc.handleRequest", request)[0]
        node = self.matching("NodeImpl.apply", request)[0]
        completion_id = re.search(r"done=(Completion@[0-9a-f]+)",node["data"])[1]
        completion = next(e for e in self.get("JraftCounterStateMachine$Completion.applied")
                          if e["data"].startswith(completion_id + " "))
        appended = next(e for e in self.matching("LogManagerImpl.appendEntries",request)
                        if any(a["method"].endswith("NodeImpl.executeApplyingTasks") for a in self.ancestors(e)))
        manager = identity(appended)
        stored = next(e for e in self.matching("RocksDBLogStorage.appendEntries",request)
                      if any(a["method"].endswith("LogManagerImpl.appendToStorage") and identity(a)==manager
                             for a in self.ancestors(e)))
        index = number(r"entry=(\d+);term=\d+;bytes=32;request="+str(request)+r"(?!\d)",stored["data"])
        fsm = next(a for a in self.ancestors(completion) if a["method"].endswith("FSMCallerImpl.doCommitted"))
        committed = next(e for e in self.get("FSMCallerImpl.onCommitted") if identity(e)==identity(fsm)
                         and appended["start"] <= e["start"] <= completion["start"]
                         and number(r"args=\[(\d+)\]", e["data"],-1)>=index)
        ballot = next(a for a in self.ancestors(committed) if a["method"].endswith("BallotBox.commitAt"))
        local_critical = any(a["method"].endswith("LogManagerImpl.appendToStorage") for a in self.ancestors(ballot))
        result.update(index=index, leader=identity(node), criticalAck="local durable" if local_critical else "follower ACK",
                      libraryToApplyMs=(completion["end"]-node["start"])/1e6)
        self.partition(result,[
            ("Client / Bolt / RPC worker wait",ingress["start"],"mixed"),
            ("RPC validation / Node.apply",node["start"],"work"),
            ("Node apply queue / LogManager admission",appended["start"],"mixed"),
            ("Parallel local persistence + replication quorum",committed["start"],"mixed"),
            ("FSM queue / apply to result",completion["start"],"mixed"),
            ("Per-request result completion",completion["end"],"work"),
            ("RPC worker wake / Bolt response / client",client["end"],"mixed")])
        self.detail(result,stored,"Leader durable RocksDB batch","Leader disk")
        for event in self.descendant(stored,"RocksDB.write"):
            self.detail(result,event,"sync WAL write","Leader disk")
        for event in self.matching("RocksDBLogStorage.appendEntries",request):
            if event["id"] != stored["id"]:
                path = re.search(r"/node-(\d+)/log",event["data"])
                self.detail(result,event,"Follower durable RocksDB batch","node-"+path[1] if path else "Follower")
        leader_port = re.search(r"nodeId=<[^/]+/(.*?)>",node["data"])[1]
        sends = [e for e in self.get("DefaultRaftClientService.appendEntries")
                 if f"server={leader_port};" in e["data"]
                 and appended["start"] <= e["start"] < committed["start"]
                 and (number(r"prev=(\d+)",e["data"],-1) < index <=
                      number(r"prev=(\d+)",e["data"],-1)+number(r"count=(\d+)",e["data"],0))]
        for event in sends:
            self.detail(result,event,"Replication dispatch","Leader network")
        self.detail(result,ballot,"Quorum-triggering durable ACK","Leader")
        self.detail(result,fsm,"FSM committed apply","Leader apply")
        result["replicationDispatchedBeforeLocalDurable"] = bool(sends and min(e["start"] for e in sends)<stored["end"])
        peer_match = re.search(r"args=\[\d+\|\d+\|([^\]]+)\]",ballot["data"])
        if not local_critical and peer_match:
            peer = peer_match[1]
            critical_send = next((e for e in sends if f"peer={peer};" in e["data"]),None)
            returned = next((a for a in self.ancestors(ballot)
                             if a["method"].endswith("Replicator.onAppendEntriesReturned")),None)
            if critical_send and returned:
                result["replicationRttMs"]=(returned["start"]-critical_send["start"])/1e6
                result["criticalPeer"]=peer

    def summarize(self, engine):
        requests = [self.trace(c,engine) for c in self.clients]
        stages = collections.defaultdict(list)
        for request in requests:
            for segment in request["segments"]:
                stages[segment["name"]].append(segment["durationMs"])
        valid = [r for r in requests if not r.get("unresolved") and r["segments"]]
        ordered = sorted(valid,key=lambda r:r["latencyMs"])
        representatives = {label:ordered[max(0,math.ceil(len(ordered)*q)-1)]
                           for label,q in [("p50",.5),("p99",.99),("max",1)]} if ordered else {}
        resources = collections.defaultdict(list)
        batches = collections.defaultdict(list)
        for e in self.events:
            if not self.window["start"]<=e["start"]<=self.window["end"]:
                continue
            if e["method"].endswith("FileChannelImpl.force"):
                match=re.search(r"/storage/([^/]+)/([^/ ]+)(.*?) args=",e["data"])
                if match:
                    node=base64.urlsafe_b64decode(match[1]+"===").decode()
                    kind="metadata" if "log.meta" in match[3] else "data" if "/segments/" in match[3] else "directory"
                    resources[node+"/force/"+kind].append((e["end"]-e["start"])/1e6)
            if e["method"].endswith("RocksDB.write"):
                ancestor=next((a for a in self.ancestors(e) if "RocksDBLogStorage" in a["method"]),None)
                if ancestor:
                    node=re.search(r"/node-(\d+)/log",ancestor["data"])
                    resources[("node-"+node[1] if node else "unknown")+"/syncWrite"].append((e["end"]-e["start"])/1e6)
            if e["method"].endswith("LogSegment.append"):
                match=re.search(r"/storage/([^/]+)/",e["data"])
                if match:
                    node=base64.urlsafe_b64decode(match[1]+"===").decode()
                    batches[node].append(number(r"count=(\d+)",e["data"],0))
            if e["method"].endswith("RocksDBLogStorage.appendEntries"):
                node=re.search(r"/node-(\d+)/log",e["data"])
                batches["node-"+node[1] if node else "unknown"].append(number(r"count=(\d+)",e["data"],0))
        return dict(metadata=self.meta, window=self.window, requests=requests, representatives=representatives,
            coverage=dict(total=len(requests),reconstructed=len(valid),errors=sum(r["outcome"].startswith("ERROR") for r in requests)),
            actualSendLatencyMs=stats([r["latencyMs"] for r in requests if not r["outcome"].startswith("ERROR")]),
            stagesMs={k:stats(v) for k,v in stages.items()},
            resources={k:dict(**stats(v),sumMs=sum(v)) for k,v in resources.items()},
            storageBatchSizes={k:dict(**stats(v),entries=sum(v)) for k,v in batches.items()})


def main():
    p=argparse.ArgumentParser()
    p.add_argument("trace",type=Path)
    p.add_argument("--engine",choices=["hyperraft","jraft"],required=True)
    p.add_argument("--output",type=Path,required=True)
    a=p.parse_args()
    result=Recording(a.trace).summarize(a.engine)
    a.output.mkdir(parents=True,exist_ok=True)
    (a.output/"analysis.json").write_text(json.dumps(result,indent=2))
    with (a.output/"requests.csv").open("w") as f:
        columns=["request","index","latencyMs","libraryToApplyMs","scheduleLagMs","perceivedMs","outcome","unresolved"]
        writer=csv.DictWriter(f,columns,extrasaction="ignore");writer.writeheader();writer.writerows(result["requests"])
    print(json.dumps(result["coverage"]))


if __name__=="__main__":main()
