"""Read retained Leader persistence batches; never execute a timed workload."""
import json
from pathlib import Path
import statistics
import sys

root = Path(sys.argv[1])
summary = json.loads((root / 'comparison.json').read_text())
assert summary['status'] == 'COMPLETE' and not summary['problems']
cases = []
for case in summary['cases']:
    folder = root / case['path']
    leader = case['stages']['leader']
    stage = 'IO_BEGIN' if case['engine'] == 'HYPERRAFT' else 'IO'
    sizes = []
    covered = []
    with (folder / 'stages.jfr.jsonl').open() as source:
        for line in source:
            event = json.loads(line)
            if event.get('node') == leader and event.get('stage') == stage:
                first, last = event['firstIndex'], event['lastIndex']
                assert last >= first
                sizes.append(last - first + 1)
                covered.extend(range(first, last + 1))
    expected = case['result']['successful']
    assert len(covered) == len(set(covered)) == expected
    cases.append(dict(order=case['order'], engine=case['engine'],
        requests=expected, batches=len(sizes), meanEntries=statistics.mean(sizes),
        medianEntries=statistics.median(sizes), maxEntries=max(sizes)))
pooled = {}
for engine in ('HYPERRAFT', 'JRAFT'):
    selected = [case for case in cases if case['engine'] == engine]
    requests = sum(case['requests'] for case in selected)
    batches = sum(case['batches'] for case in selected)
    pooled[engine] = dict(requests=requests, batches=batches,
                          meanEntries=requests / batches)
result = dict(status='PASS', source=summary['source'], runId=41167409525,
    cases=cases, pooled=pooled, newTimedBenchmark='NOT_RUN',
    interpretation='Actual Leader append batches, not configured capacity; native batch limits differ.')
Path(sys.argv[2]).write_text(json.dumps(result, indent=2) + '\n')
print(json.dumps(pooled, indent=2))
