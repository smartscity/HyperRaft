"""Partition position 6 using existing markers; never infer unobserved queue costs."""
import json
from collections import defaultdict
from normal_repeated_analysis import distribution
from normal_stage_analysis import indexed


def correlate(events, requests, leader):
    markers = defaultdict(list)
    for event in events:
        if (event.get('type') == 'io.hyperraft.WriteStage' and event.get('node') == leader
                and event.get('stage') in ['RESERVED', 'SUBMITTED', 'IO_BEGIN']):
            markers[event['stage']].append(dict(event, startNanos=event['atNanos']))
    boundaries = {stage: indexed(markers[stage]) for stage in ['RESERVED', 'SUBMITTED', 'IO_BEGIN']}
    parts = dict(reservedToSubmitted=[], submittedToIo=[])
    for request in requests:
        index = request['index']
        try:
            times = [boundaries[stage][index]['startNanos'] for stage in boundaries]
        except KeyError as error:
            raise ValueError('missing storage handoff marker') from error
        if times != sorted(times):
            raise ValueError('unordered storage handoff markers')
        first, second = times[1]-times[0], times[2]-times[1]
        if first+second != request['stages']['storage_queue']:
            raise ValueError('storage queue partition mismatch')
        parts['reservedToSubmitted'].append(first)
        parts['submittedToIo'].append(second)
    return dict(requests=len(requests), spans={k: distribution(v) for k, v in parts.items()},
                limit='Reserved-to-submitted includes pending residence and dispatch preparation; '
                      'submitted-to-I/O includes remaining submission and shared worker delay. '
                      'Neither span isolates a pure queue or scheduler cost.')


def analyze(folder, leader):
    events = [json.loads(line) for line in (folder/'stages.jfr.jsonl').read_text().splitlines()]
    rows = [json.loads(line) for line in (folder/'request-stages.jsonl').read_text().splitlines()]
    return correlate(events, rows, leader)
