"""Optional caller-driven Linux host observations; never runs on a Raft thread."""
from __future__ import annotations

import json
import os
import time
from datetime import datetime, timezone
from pathlib import Path

from plan import write_json


def bounded_text(path):
    try:
        with Path(path).open() as stream:
            return stream.read(131072)
    except OSError:
        return None


def host_snapshot(proc=Path('/proc'), cgroup=Path('/sys/fs/cgroup')):
    """Keep raw counters and their scope; missing Linux facilities remain null."""
    return {
        'timestamp': datetime.now(timezone.utc).isoformat(),
        'monotonicNanos': time.monotonic_ns(),
        'stat': bounded_text(proc / 'stat'),
        'cpuPressure': bounded_text(proc / 'pressure/cpu'),
        'ioPressure': bounded_text(proc / 'pressure/io'),
        'loadavg': bounded_text(proc / 'loadavg'),
        # These are the visible cgroup root's counters, not assumed JVM quotas.
        'cgroupCpuStat': bounded_text(cgroup / 'cpu.stat'),
    }


class HostTelemetry:
    """Own one bounded JSONL file, sampled by the existing launcher polling loop."""

    def __init__(self, directory):
        self.path = Path(directory) / 'host-samples.jsonl'
        self.next_sample = 0.0
        self.count = 0
        write_json(Path(directory) / 'host-environment.json', {
            'schemaVersion': 1, 'scope': 'local-runner-host;not-remote-servers',
            'policy': 'caller-driven-1Hz;max7202;v1', 'cpuCount': os.cpu_count(),
            'affinity': sorted(os.sched_getaffinity(0)) if hasattr(os, 'sched_getaffinity') else None,
            'cpuMaxAtVisibleCgroupRoot': bounded_text('/sys/fs/cgroup/cpu.max'),
            'cpusetAtVisibleCgroupRoot': bounded_text('/sys/fs/cgroup/cpuset.cpus.effective'),
            'cgroupMembership': bounded_text('/proc/self/cgroup'),
            'cgroupScope': '/sys/fs/cgroup;parent or nested quotas are not inferred',
        })

    def sample(self, stage, force=False):
        now = time.monotonic()
        if self.count >= 7202 or not force and now < self.next_sample:
            return
        with self.path.open('a') as stream:
            stream.write(json.dumps(host_snapshot() | {'stage': stage}) + '\n')
        self.count += 1
        self.next_sample = now + 1


def cpu_counters(text):
    line = next((line for line in (text or '').splitlines() if line.startswith('cpu ')), None)
    if line is None:
        return None
    values = [int(v) for v in line.split()[1:9]]
    return values if len(values) == 8 and all(v >= 0 for v in values) else None


def pressure_total(text):
    line = next((line for line in (text or '').splitlines() if line.startswith('some ')), None)
    return int(dict(item.split('=') for item in line.split()[1:])['total']) if line else None


def interval_metrics(first, last):
    """Guest CPU ticks exclude double-counted guest fields; PSI is stall time."""
    elapsed = (last['monotonicNanos'] - first['monotonicNanos']) / 1e9
    output = {'observedSeconds': elapsed}
    a, b = cpu_counters(first['stat']), cpu_counters(last['stat'])
    if elapsed <= 0 or a is None or b is None or any(y < x for x, y in zip(a, b)):
        return output | {'status': 'UNKNOWN'}
    delta = [y - x for x, y in zip(a, b)]
    total = sum(delta)
    if total <= 0:
        return output | {'status': 'UNKNOWN'}
    output |= {'status': 'OBSERVED', 'cpuBusyPercent': sum(delta[i] for i in (0, 1, 2, 5, 6)) / total * 100,
               'iowaitPercent': delta[4] / total * 100, 'stealPercent': delta[7] / total * 100}
    for field in ('cpuPressure', 'ioPressure'):
        start, end = pressure_total(first[field]), pressure_total(last[field])
        output[field + 'SomePercent'] = ((end - start) / (elapsed * 1e6) * 100
                                         if start is not None and end is not None and end >= start else None)
    def throttled(text):
        return dict(line.split() for line in (text or '').splitlines()).get('throttled_usec')
    start, end = throttled(first['cgroupCpuStat']), throttled(last['cgroupCpuStat'])
    output['visibleCgroupThrottledUsec'] = (int(end) - int(start)
        if start is not None and end is not None and int(end) >= int(start) else None)
    return output


def measurement_host_metrics(attempt):
    """Use only samples inside the local Client's before/after wall-clock markers."""
    attempt = Path(attempt)
    samples_path = attempt / 'host-samples.jsonl'
    journals = list(attempt.glob('processes/client/report/*/observations.jsonl'))
    if not samples_path.is_file() or len(journals) != 1:
        return {'status': 'UNKNOWN'}
    phases = [json.loads(line) for line in journals[0].read_text().splitlines()]
    markers = {p['phase']: datetime.fromisoformat(p['timestamp'].replace('Z', '+00:00')) for p in phases}
    if not {'before-measure', 'after-measure'} <= markers.keys():
        return {'status': 'UNKNOWN'}
    rows = [json.loads(line) for line in samples_path.read_text().splitlines()]
    rows = [r for r in rows if markers['before-measure'] <= datetime.fromisoformat(r['timestamp'])
            <= markers['after-measure']]
    if len(rows) < 2:
        return {'status': 'UNKNOWN'}
    return interval_metrics(rows[0], rows[-1]) | {
        'samples': len(rows), 'scope': 'local-host;inside-wall-clock-phase-markers;approximate-edges',
        'phaseMarkerSeconds': (markers['after-measure'] - markers['before-measure']).total_seconds()}
