"""Locate tails without trimming samples or inferring causes from GC totals.

The main comparison must already have passed raw-manifest and correlation checks.
"""
import argparse
import json
from pathlib import Path

from normal_repeated_analysis import distribution


def analyze(root):
    summary = json.loads((root / 'comparison.json').read_text())
    if summary.get('status') != 'COMPLETE' or len(summary.get('cases', [])) != 18:
        raise ValueError('complete eighteen-sample comparison required')
    cases = []
    for case in summary['cases']:
        folder = root / case['path']
        with (folder / 'request-stages.jsonl').open() as stream:
            requests = [json.loads(line) for line in stream]
        if len(requests) != case['successful']:
            raise ValueError('request accounting mismatch')
        prefix = f"hyperraft-{case['leader']}-state-"
        gc, monitors, force = [], [], []
        with (folder / 'stages.jfr.jsonl').open() as stream:
            for line in stream:
                event = json.loads(line)
                if event['type'] == 'jdk.GCPhasePause':
                    gc.append(event['durationNanos'])
                if (event['type'] == 'io.hyperraft.DiagnosticSpan'
                        and event.get('stage', '').startswith('FORCE_')):
                    force.append(event)
                if (event['type'] == 'jdk.JavaMonitorEnter'
                        and (event.get('thread') or '').startswith(prefix)
                        and (event.get('stack') or [''])[0].startswith(
                            'io.hyperraft.storage.log.FileLogStorage.')):
                    monitors.append(event)
        slow = [request for request in requests if request['total'] > 500e6]
        cases.append(dict(
            case=folder.parent.name,
            count=len(requests),
            over500msCount=len(slow),
            over500msIds=[request['requestId'] for request in slow],
            allOver500msInFinal64=(all(request['requestId'] > len(requests)-64
                                      for request in slow) if slow else None),
            slowestRequest=max(requests, key=lambda request: request['total']),
            gcPauses=distribution(gc) if gc else None,
            longestLeaderStorageMonitors=sorted(
                monitors, key=lambda event: event['durationNanos'], reverse=True)[:3],
            longestForceOperations=sorted(
                force, key=lambda event: event['endNanos']-event['startNanos'], reverse=True)[:6]))
    return dict(
        semantics='Exploratory location of tails. All completed requests remain in primary results. '
                  'Force durations are software wall spans, not isolated physical device service; '
                  '>=1ms monitor events are thresholded; GC event duration alone is not causal attribution.',
        cases=cases)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('root', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    args.output.write_text(json.dumps(analyze(args.root), indent=2)+'\n')


if __name__ == '__main__':
    main()
