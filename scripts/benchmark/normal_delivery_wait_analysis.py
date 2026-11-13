"""Exclusive offline work partitions inside observed stage-5 wait windows.

No new producer probes are introduced. Existing APPLY_EXECUTE includes the full
entry applier/result encoding; business COMPUTE/INSTALL is only its narrower view.
Unobserved remainder includes observer cost and pauses, never presumed CPU idle.
"""
from collections import defaultdict
import json
from pathlib import Path

from normal_delivery_barriers import union
from normal_repeated_analysis import distribution


def exclusive(start, end, first, second=()):
    """Give first intervals precedence, then second-only coverage and remainder."""
    if start > end:
        raise ValueError('negative parent wait')
    first = list(first)
    second = list(second)
    a = union(first).overlap(start, end)
    both = union(first + second).overlap(start, end)
    values = dict(first=a, second=both-a, remainder=end-start-both)
    if any(v < 0 for v in values.values()) or sum(values.values()) != end-start:
        raise ValueError('work partition does not close')
    return values


def analyze(folder, barriers):
    folder = Path(folder)
    events = defaultdict(list)
    apply, retirement, callbacks = defaultdict(list), defaultdict(list), defaultdict(list)
    with (folder / 'stages.jfr.jsonl').open() as source:
        for line in source:
            event = json.loads(line)
            if event['type'] != 'io.hyperraft.DiagnosticSpan':
                continue
            stage = event.get('stage', '')
            events[stage].append(event)
            span = (event['startNanos'], event['endNanos'])
            if stage == 'APPLY_EXECUTE':
                apply[event['threadId']].append(span)
            elif stage.startswith('WRITE_RETIRE_'):
                retirement[event['threadId']].append(span)
            elif stage == 'WRITE_RESULT_DELIVER':
                callbacks[event['threadId']].append(span)
    notifications = defaultdict(list)
    for event in events['WRITE_RESULT_PUBLISHED']:
        notifications[event['threadId']].append((event['startNanos'], event['endNanos']))
    markers = defaultdict(list)
    own_retirement = defaultdict(list)
    for stage, samples in events.items():
        for event in samples:
            for field in ('requestId', 'firstIndex'):
                markers[(stage, event['group'], field, event[field])].append(event)
            if stage.startswith('WRITE_RETIRE_'):
                own_retirement[(event['group'], event['requestId'])].append(event)
    apply_union = {thread: union(spans) for thread, spans in apply.items()}
    apply_notice_union = {thread: union(apply[thread] + notifications[thread])
                          for thread in set(apply) | set(notifications)}
    retirement_union = {thread: union(spans) for thread, spans in retirement.items()}
    combined_union = {thread: union(retirement[thread] + callbacks[thread])
                      for thread in set(retirement) | set(callbacks)}
    def one(stage, group, field, value):
        matches = markers[(stage, group, field, value)]
        if len(matches) != 1:
            raise ValueError('missing or ambiguous detail milestone: ' + stage)
        return matches[0]
    rows, values = [], defaultdict(list)
    for row in barriers['rows']:
        group, rid, index = row['group'], row['requestId'], row['index']
        visible = one('WRITE_APPLY_ENTRY_VISIBLE', group, 'firstIndex', index)
        notified = one('WRITE_RESULT_PUBLISHED', group, 'firstIndex', index)
        decided = one('SERVER_RESPONSE', group, 'requestId', rid)
        retired = one('WRITE_RETIRE_DELIVERY_ENQUEUE', group, 'requestId', rid)
        delivered = one('WRITE_RESULT_DELIVER', group, 'requestId', rid)
        begin, end = visible['startNanos'], notified['startNanos']
        observed = apply_union.get(visible['threadId'])
        work = observed.overlap(begin, end) if observed else 0
        observed = apply_notice_union.get(visible['threadId'])
        notice_work = observed.overlap(begin, end) if observed else 0
        before_notice = dict(first=work, second=notice_work-work, remainder=end-begin-notice_work)
        own = own_retirement[(group, rid)]
        if len(own) != 7 or any(e['threadId'] != retired['threadId'] for e in own):
            raise ValueError('incomplete retirement operation coverage')
        own_work = exclusive(decided['startNanos'], retired['endNanos'],
                             [(e['startNanos'], e['endNanos']) for e in own])
        begin, end, thread = retired['endNanos'], delivered['startNanos'], delivered['threadId']
        observed = retirement_union.get(thread)
        cleanup = observed.overlap(begin, end) if observed else 0
        observed = combined_union.get(thread)
        both = observed.overlap(begin, end) if observed else 0
        dispatch = dict(first=cleanup, second=both-cleanup, remainder=end-begin-both)
        begin, end, thread = notified['startNanos'], decided['startNanos'], delivered['threadId']
        observed = retirement_union.get(thread)
        cleanup = observed.overlap(begin, end) if observed else 0
        observed = combined_union.get(thread)
        both = observed.overlap(begin, end) if observed else 0
        before_decision = dict(first=cleanup, second=both-cleanup, remainder=end-begin-both)
        for parent, parts in [('visibleToNotification', before_notice),
                              ('notificationToDecision', before_decision),
                              ('decisionToRetired', own_work), ('retiredToDelivery', dispatch)]:
            if any(value < 0 for value in parts.values()) or sum(parts.values()) != row['partsNanos'][parent]:
                raise ValueError('child-parent mismatch')
        parts = dict(notificationLaterApply=before_notice['first'], notificationPriorNotices=before_notice['second'],
                     notificationRemaining=before_notice['remainder'],
                     decisionOtherRetirement=before_decision['first'], decisionPriorCallbacks=before_decision['second'],
                     decisionWaitRemaining=before_decision['remainder'],
                     ownRetirement=own_work['first'], decisionRemaining=own_work['remainder'],
                     otherRetirement=dispatch['first'], priorCallbacksExcludingRetirement=dispatch['second'],
                     dispatchRemaining=dispatch['remainder'])
        for key, value in parts.items():
            values[key].append(value)
        rows.append(dict(requestId=rid, index=index, partsNanos=parts))
    return dict(status='PASS', count=len(rows), rows=rows,
                parts={key: distribution(value) for key,value in values.items()})
