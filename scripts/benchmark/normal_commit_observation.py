"""Partition commit-to-Apply observations without making callbacks prerequisites.

Durable metadata is published before COMMIT_DURABLE is recorded. An already
running State worker can observe it before either that marker or the owner's
COMMITTED receipt marker. Preserve these orderings, original clocks and signed
offsets; never move production Apply or rewrite a late marker into an earlier one.
"""
from collections import Counter
import statistics

PARTS = ('storageQueue', 'persistence', 'ownerPickup', 'applyHandoff')


def commit_window(boundaries, compute_start):
    """Legacy interval-intersection view, retained for historical consumers."""
    if boundaries != sorted(boundaries) or compute_start < boundaries[0]:
        raise ValueError('unordered commit observations')
    clipped = [min(compute_start, point) for point in boundaries] + [compute_start]
    return [end - start for start, end in zip(clipped, clipped[1:])]


def observe(boundaries, compute_start):
    """Return schema-2 request intervals and separately observed late receipts.

    The owner marker is a receipt observation, not a prerequisite for Apply.
    Before-marker Apply leaves the actual force/publication split UNKNOWN; the
    numeric interval is explicitly an execution/publication observation window.
    """
    if len(boundaries) != 4 or boundaries != sorted(boundaries):
        raise ValueError('unordered commit execution/receipt observations')
    dispatch, begin, durable, callback = boundaries
    if compute_start < begin:
        raise ValueError('Apply precedes commit execution entry')
    if compute_start < durable:
        order = 'APPLY_BEFORE_DURABLE_MARKER'
        intervals = [(dispatch,begin), (begin,compute_start),
                     (compute_start,compute_start), (compute_start,compute_start)]
        persistence_meaning = 'EXECUTION_PUBLICATION_OBSERVATION_WINDOW'
    elif compute_start < callback:
        order = 'DURABLE_MARKER_THEN_APPLY_THEN_CALLBACK'
        intervals = [(dispatch,begin), (begin,durable), (durable,durable),
                     (durable,compute_start)]
        persistence_meaning = 'EXECUTE_TO_DURABLE_MARKER'
    else:
        order = 'CALLBACK_BEFORE_APPLY'
        intervals = [(dispatch,begin), (begin,durable), (durable,callback),
                     (callback,compute_start)]
        persistence_meaning = 'EXECUTE_TO_DURABLE_MARKER'
    parts = {key: b-a for key,(a,b) in zip(PARTS,intervals)}
    if sum(parts.values()) != compute_start-dispatch:
        raise ValueError('commit observation partition does not close')
    return dict(schemaVersion=2, order=order, partsNanos=parts,
        intervalsNanos={key:list(interval) for key,interval in zip(PARTS,intervals)},
        legacyPartsNanos=dict(zip(PARTS,commit_window(boundaries,compute_start))),
        milestonesNanos=dict(dispatch=dispatch,executionBegin=begin,durableMarker=durable,
                             ownerCallback=callback,applyBegin=compute_start),
        signedCallbackMinusApplyNanos=callback-compute_start,
        signedDurableMarkerMinusApplyNanos=durable-compute_start,
        ownerCallbackAfterApply=callback>compute_start,
        durableMarkerAfterApply=durable>compute_start,
        lateOwnerCallbackNanos=callback-compute_start if callback>compute_start else 0,
        lateDurableMarkerNanos=durable-compute_start if durable>compute_start else 0,
        persistenceMeaning=persistence_meaning,
        forceAndPublicationPoint='UNKNOWN: post-publication marker is not the linearization timestamp',
        interpretation='Observed request-wait partition, not unique causal attribution; late markers are outside the completed wait')


def summarize(observations):
    """Summarize order counts; original per-request clocks remain in raw events."""
    if not observations or any(o['schemaVersion'] != 2 for o in observations):
        raise ValueError('complete schema-2 commit observations required')
    offsets = {}
    for name in ('signedCallbackMinusApplyNanos','signedDurableMarkerMinusApplyNanos'):
        values = [o[name] for o in observations]
        offsets[name] = dict(count=len(values),meanNanos=statistics.mean(values),
                             minimumNanos=min(values),maximumNanos=max(values))
    return dict(schemaVersion=2,requests=len(observations),
        orders=dict(Counter(o['order'] for o in observations)),
        ownerCallbackAfterApplyCount=sum(o['ownerCallbackAfterApply'] for o in observations),
        durableMarkerAfterApplyCount=sum(o['durableMarkerAfterApply'] for o in observations),
        signedOffsets=offsets,
        clocks='Original event clocks are retained in stages.jfr.jsonl; cold observation outputs also retain all five milestones')
