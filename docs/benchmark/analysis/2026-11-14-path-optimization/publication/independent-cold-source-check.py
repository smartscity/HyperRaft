#!/usr/bin/env python3
"""Independent source, complete-manifest and twelve-cold-request audit.

Only Python's standard library is used. No benchmark/reducer is imported or run.
Exit 0 means this audit's stated scope passed; it is not performance acceptance.
Exit 1 means failed checks; exit 2 means an unreadable or malformed input.
Use --fixture with explicit historical --before-source/--s1-source and --output
for development. Such results are labelled OLD_FIXTURE_ONLY, never new evidence.
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import sys

BEFORE = 'e4fd19f9a910aa8bb8e9c46ddece76ac027d596e'
S1 = 'b7862af67b9952d76e94bd0d42f85a6285d3476e'
SHA = re.compile(r'[0-9a-f]{40}\Z')
DIGEST = re.compile(r'[0-9a-f]{64}\Z')
PARENTS = ('admission', 'consensus_apply', 'compute', 'install', 'delivery',
           'storage_queue', 'storage_io', 'replication', 'commit_ready',
           'commit_queue', 'commit_io', 'apply_dispatch')
PARTITION = ('admission', 'commit_ready', 'apply_dispatch', 'compute', 'install', 'delivery')


def load(path):
    def unique(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError('duplicate JSON key: ' + key)
            result[key] = value
        return result
    with path.open(encoding='utf-8') as source:
        return json.load(source, object_pairs_hook=unique)


def digest(path):
    value = hashlib.sha256()
    with path.open('rb') as source:
        for block in iter(lambda: source.read(1024 * 1024), b''):
            value.update(block)
    return value.hexdigest()


class Audit:
    def __init__(self):
        self.passed = 0
        self.errors = []

    def require(self, condition, where, actual=None, expected=None):
        if condition:
            self.passed += 1
        else:
            self.errors.append(dict(location=where, actual=actual, expected=expected))
        return condition

    def equal(self, actual, expected, where):
        return self.require(actual == expected, where, actual, expected)

    def source(self, actual, expected, where):
        self.equal(actual.get('commit'), expected, where + '/commit')
        self.equal(actual.get('dirty'), False, where + '/clean')
        self.require(isinstance(actual.get('treeSha256'), str)
                     and DIGEST.fullmatch(actual['treeSha256']) is not None, where + '/treeSha256')


def inside(root, relative):
    if not isinstance(relative, str) or Path(relative).is_absolute():
        raise ValueError('invalid relative evidence path')
    path = root / relative
    if not path.resolve().is_relative_to(root.resolve()):
        raise ValueError('evidence path escapes selected directory')
    return path


def verify_manifest(root, audit):
    manifest = load(root / 'manifest.json')
    if not isinstance(manifest, dict):
        raise ValueError('manifest is not a mapping')
    actual = {path.relative_to(root).as_posix() for path in root.rglob('*')
              if path.is_file() and path.name not in ('manifest.json', 'summary.json')}
    audit.equal(sorted(actual), sorted(manifest), root.name + '/complete-manifest-file-set')
    hashes = []
    for relative, expected in sorted(manifest.items()):
        path = inside(root, relative)
        observed = digest(path)
        audit.equal(observed, expected, root.name + '/sha256/' + relative)
        hashes.append(dict(path=relative, sha256=observed, expectedSha256=expected))
    return dict(files=len(hashes), manifestSha256=digest(root / 'manifest.json'), filesVerified=hashes)


def cold_plan():
    result = []
    for profile in ('probe-free', 'diagnostic'):
        for trial in (1, 2, 3):
            for engine in (('HYPERRAFT', 'JRAFT') if trial % 2 else ('JRAFT', 'HYPERRAFT')):
                result.append(dict(name=f'{profile}-{trial}-{engine}', profile=profile,
                                   trial=trial, engine=engine))
    return result


def one(events, description):
    if len(events) != 1:
        raise ValueError(f'{description}: expected exactly one raw marker, got {len(events)}')
    return events[0]


def trace_parents(folder, raw, reported, leader, index, audit, location):
    """Stream every exported event; retain only two small boundary event families."""
    metadata = load(folder / 'stages.jfr.metadata.json')
    audit.equal(metadata.get('exportTruncated'), False, location + '/trace-not-truncated')
    types, boundaries = Counter(), []
    failures, sampling, signals = 0, 0, 0
    with (folder / 'stages.jfr.jsonl').open(encoding='utf-8') as source:
        for line in source:
            event = json.loads(line)
            kind = event['type']
            types[kind] += 1
            sampling += kind in ('jdk.ExecutionSample', 'jdk.NativeMethodSample')
            signals += event.get('thread') == 'SIGUSR2 handler'
            failures += kind.startswith('io.hyperraft') and (bool(event.get('failed'))
                        or event.get('stage') in ('PROBE_FAILED', 'ADMISSION_PROBE_FAILED', 'IO_FAILED'))
            if kind == 'io.hyperraft.AccountStage':
                boundaries.append(event)
            elif kind == 'io.hyperraft.WriteStage':
                boundaries.append(dict(event, startNanos=event['atNanos'], endNanos=event['atNanos'], requestId=0))
    audit.equal(dict(types), metadata.get('eventTypes'), location + '/trace-type-coverage')
    audit.equal(sum(types.values()), metadata.get('exportedEvents'), location + '/trace-total-coverage')
    for value, label in ((failures, 'probe-failures'), (sampling, 'async-sampling-events'), (signals, 'signal-events')):
        audit.equal(value, 0, location + '/' + label)
    request = one([event for event in boundaries if event['stage'] == 'REQUEST'], 'REQUEST')
    ready = one([event for event in boundaries if event['stage'] == 'SINGLE_READY'], 'SINGLE_READY')
    audit.equal(request['requestId'], 1, location + '/trace-request-id')
    begin, end = request['startNanos'], request['endNanos']
    audit.equal(end - begin, raw['e2eNanos'], location + '/trace-vs-driver-e2e')
    audit.equal(ready['endNanos'], raw['baseline']['readyNanos'], location + '/ready-marker')
    audit.require(begin >= ready['endNanos'], location + '/request-after-ready')
    for event in boundaries:
        rid = event.get('requestId', 0)
        if rid:
            audit.require(rid == 1 and (event['stage'] == 'BIND' or event['startNanos'] >= begin),
                          location + '/no-earlier-business-marker', dict(stage=event['stage'], requestId=rid))
        if event['stage'] in ('IO', 'DURABLE', 'COMMIT_DURABLE') and event.get('lastIndex', 0) <= index - 1:
            audit.require(event['endNanos'] < begin, location + '/initialization-persistence-before-issue')
    local = [event for event in boundaries if event.get('node') == leader]
    binding = one([event for event in local if event['stage'] == 'BIND' and event['requestId'] == 1], 'leader BIND')
    audit.equal(binding['firstIndex'], index, location + '/trace-log-index')

    def point(stage, first=False, request_id=False, cumulative=False):
        candidates = [event for event in local if event['stage'] == stage and
                      (event.get('requestId') == 1 if request_id else
                       (event.get('lastIndex', 0) >= index if cumulative else
                        event.get('firstIndex', 0) <= index <= event.get('lastIndex', 0)))]
        if first and candidates:
            return min(candidates, key=lambda event: event['startNanos'])
        return one(candidates, leader + '/' + stage)

    hyperraft = raw['engine'] == 'HYPERRAFT'
    accepted = point('RESERVED' if hyperraft else 'ACCEPT', request_id=not hyperraft)['startNanos']
    compute, install = point('COMPUTE', request_id=True), point('INSTALL', request_id=True)
    io = point('IO_BEGIN' if hyperraft else 'IO')
    persisted = point('DURABLE')['endNanos'] if hyperraft else io['endNanos']
    sent = point('SENT' if hyperraft else 'SEND', first=True)['startNanos']
    ack = point('ACK', first=True, cumulative=hyperraft)['startNanos']
    commit = point('COMMIT_SUBMITTED' if hyperraft else 'COMMIT_READY', cumulative=True)['startNanos']
    audit.equal(compute['endNanos'], install['startNanos'], location + '/business-boundary-contiguous')
    audit.require(begin <= accepted <= commit <= compute['startNanos'] <= compute['endNanos']
                  <= install['endNanos'] <= end, location + '/nonoverlapping-chain-order')
    parents = dict(admission=accepted-begin, consensus_apply=compute['startNanos']-accepted,
                   compute=compute['endNanos']-compute['startNanos'],
                   install=install['endNanos']-install['startNanos'], delivery=end-install['endNanos'],
                   storage_queue=io['startNanos']-accepted, storage_io=persisted-io['startNanos'],
                   replication=ack-sent, commit_ready=commit-accepted,
                   apply_dispatch=compute['startNanos']-commit)
    if hyperraft:
        commit_begin = point('COMMIT_IO_BEGIN', cumulative=True)['startNanos']
        commit_end = point('COMMIT_DURABLE', cumulative=True)['startNanos']
        parents.update(commit_queue=commit_begin-commit, commit_io=commit_end-commit_begin)
    audit.require(all(type(value) is int and value >= 0 for value in parents.values()), location + '/nonnegative-parents')
    audit.equal(sum(parents[key] for key in PARTITION), end-begin, location + '/1+9+12+3+4+5=E2E')
    audit.equal(parents['consensus_apply'], parents['commit_ready']+parents['apply_dispatch'], location + '/2=9+12')
    audit.equal(parents, reported.get('stages'), location + '/reported-twelve-parents')
    milestones = dict(issue=0, accepted=accepted-begin, sent=sent-begin, ack=ack-begin,
                      commit=commit-begin, compute=compute['startNanos']-begin,
                      install=install['startNanos']-begin, installed=install['endNanos']-begin, result=end-begin)
    audit.equal(milestones, reported.get('milestonesNanos'), location + '/reported-milestones')
    return dict(exportedEvents=sum(types.values()), retainedBoundaryEvents=len(boundaries),
                parentsNanos={key: parents.get(key) for key in PARENTS},
                notApplicable=[] if hyperraft else ['commit_queue', 'commit_io'], milestonesNanos=milestones,
                atomicChildren='NOT_VERIFIED; this independent audit checks parent boundaries only')


def verify_cold_case(root, plan, case, report, source, atomic, audit):
    name = plan['name']
    audit.equal(case.get('plan'), plan, name + '/receipt-plan')
    audit.equal(case.get('exitCode'), 0, name + '/exit')
    audit.equal(case.get('error'), None, name + '/error')
    folder = inside(root, case['folder'])
    raw, environment = load(folder / 'single.json'), load(folder / 'environment.json')
    diagnostic = plan['profile'] == 'diagnostic'
    expected = dict(nodes=3, groups=1, mode='NORMAL', engine=plan['engine'], status='PASS', inflight=1,
                    warmupRequests=0, preloadRequests=0, diagnostic=diagnostic, atomicProbeProfile=atomic and diagnostic,
                    replicationWindowRequested=1, accountHistory='SHARED', emptyBusinessBefore=True,
                    successful=1, raftEntries=1, replicaAgreement='PASS', acknowledgedHistory='PASS', calculationPlacement='PASS')
    for key, value in expected.items():
        audit.equal(raw.get(key), value, name + '/single/' + key)
    audit.equal(environment.get('gitCommit'), source, name + '/source')
    audit.equal(environment.get('gitDirty'), False, name + '/clean')
    audit.equal(environment.get('engine'), plan['engine'].lower(), name + '/engine')
    audit.equal(environment.get('diagnosticRecording'), diagnostic, name + '/diagnostic-recording')
    audit.equal(environment.get('physicalObservation'), diagnostic, name + '/physical-observation')
    audit.equal(raw.get('classPreparation', {}).get('businessRequests'), 0, name + '/class-preparation-business-requests')
    for key in ('jdkVersion', 'cpuModel', 'cpuCores', 'filesystem', 'isolation'):
        audit.require(environment.get(key) not in (None, 'UNKNOWN'), name + '/known-environment/' + key)
    audit.equal(raw.get('calculations'), [{'applyCalculations': 1, 'preparedRequests': 0}] * 3, name + '/exactly-once-apply')
    driver = raw['driver']
    row = one(driver['rows'], name + '/driver')
    for key, value in dict(request=1, intent=0, outcome='SUCCESS', failure='').items():
        audit.equal(row.get(key), value, name + '/driver/' + key)
    audit.equal(driver.get('pendingHighWater'), 1, name + '/pending-high-water')
    audit.equal(driver.get('issuedPerGroup'), {row['group']: 1}, name + '/issued-per-group')
    clocks = [row[key] for key in ('scheduledNanos', 'issuedNanos', 'completedNanos')]
    audit.require(all(type(value) is int for value in clocks) and 0 <= clocks[0] <= clocks[1] <= clocks[2], name + '/driver-clock-order')
    elapsed = clocks[2] - clocks[1]
    audit.equal(elapsed, raw.get('e2eNanos'), name + '/raw-e2e')
    audit.require(driver['elapsedNanos'] >= clocks[2], name + '/driver-covers-completion')
    audit.equal(elapsed, report.get('e2eNanos'), name + '/reported-e2e')
    for key, value in (plan | {'folder': case['folder'], 'diagnostic': diagnostic}).items():
        audit.equal(report.get(key), value, name + '/reported/' + key)
    baseline = raw['baseline']
    audit.require(baseline['observations'] >= 2 and baseline['readyNanos'] - baseline['stableStartNanos'] >= 500_000_000,
                  name + '/stable-ready-half-second')
    audit.equal(report.get('baseline'), baseline, name + '/reported-baseline')
    before, after = baseline['snapshot'], raw['after']
    leader_row = one([replica for replica in before['replicas'] if replica['isLeader']], name + '/leader')
    leader, initial = leader_row['node'], leader_row['lastIndex']
    audit.require(before['leaderTerm'] > 0, name + '/positive-term')
    audit.equal(before['leaderTerm'], after['leaderTerm'], name + '/unchanged-term')
    audit.equal({replica['node'] for replica in before['replicas']}, {replica['node'] for replica in after['replicas']}, name + '/same-replicas')
    for snapshot, index in ((before, initial), (after, initial+1)):
        audit.equal(len(snapshot['replicas']), 3, name + '/three-replicas')
        audit.equal(len({replica['node'] for replica in snapshot['replicas']}), 3, name + '/distinct-replicas')
        for replica in snapshot['replicas']:
            audit.require(replica['healthy'] is True and replica['leader'] == leader
                          and replica['isLeader'] == (replica['node'] == leader)
                          and all(replica[position] == index for position in ('lastIndex', 'committedIndex', 'appliedIndex')),
                          name + '/converged-replica', replica, index)
    for field in ('noPreviousBusiness', 'oneEntryEachReplica'):
        audit.equal(report.get(field), 'PASS', name + '/reported/' + field)
    if raw['engine'] == 'JRAFT':
        native = dict(maxReplicatorInflightMsgs=1, maxEntriesSize=32, maxByteCountPerRpc=49152,
                      applyBatch=32, pipeline=True, sync=True, syncMeta=True, disruptorBufferSize=4096)
        for key, value in native.items():
            audit.equal(raw.get('nativeSettings', {}).get(key), value, name + '/native/' + key)
    log = (root / (name + '.log')).read_text(encoding='utf-8')
    audit.require('[Byte Buddy] ERROR' not in log and 'SIGUSR2 handler' not in log, name + '/no-log-interference')
    result = dict(name=name, engine=plan['engine'], profile=plan['profile'], trial=plan['trial'],
                  e2eNanos=elapsed, e2eMs=elapsed/1_000_000, leader=leader, initialIndex=initial,
                  environment={key: environment.get(key) for key in ('jdkVersion', 'jdkVendor', 'os', 'architecture', 'cpuModel',
                      'cpuCores', 'memoryBytes', 'filesystem', 'disk', 'isolation', 'consistency')})
    if diagnostic:
        result['trace'] = trace_parents(folder, raw, report, leader, initial+1, audit, name)
    else:
        audit.equal(list(folder.glob('stages.jfr*')), [], name + '/probe-free-no-recording')
        result['trace'] = dict(status='NOT_APPLICABLE', reason='probe-free control has no diagnostic trace')
    return result


def main(args):
    audit = Audit()
    output = dict(schemaVersion=1, evidenceClass='OLD_FIXTURE_ONLY' if args.fixture else 'ACTIONS_RAW_INDEPENDENT_AUDIT',
                  expected=dict(runId=args.run_id, source=args.source, before=args.before_source, s1=args.s1_source),
                  scope=dict(completeSteadyAndColdManifestHashes=True, coldRawDriverE2E=True,
                             coldDiagnosticTwelveParents=True, atomicChildren='NOT_VERIFIED',
                             causalAttribution='NOT_VERIFIED', performanceAcceptance='NOT_EVALUATED; use independent-check.py pooled steady samples'),
                  coldCases=[], manifests={}, sourceBinding={})
    try:
        if not all(SHA.fullmatch(value) for value in (args.source, args.before_source, args.s1_source)):
            raise ValueError('expected source identities must be explicit full SHA-1 values')
        if args.fixture and (args.before_source == BEFORE or args.s1_source == S1):
            raise ValueError('historical fixture requires explicit historical before and s1 pins')
        root, report = Path(args.raw).resolve(), Path(args.report).resolve()
        steady, cold = load(root/'measurement/receipt.json'), load(root/'cold/receipt.json')
        summary, single = load(report/'pipeline-summary.json'), load(report/'single-summary.json')
        audit.equal(steady.get('status'), 'COMPLETE', 'steady/status')
        audit.equal(cold.get('status'), 'COMPLETE', 'cold/status')
        audit.equal(steady.get('sources'), steady.get('finalSources'), 'steady/unchanged-sources')
        audit.equal(cold.get('source'), cold.get('finalSource'), 'cold/unchanged-source')
        audit.equal(steady.get('binaries'), steady.get('finalBinaries'), 'steady/unchanged-binaries')
        audit.equal(cold.get('binaries'), cold.get('finalBinaries'), 'cold/unchanged-binaries')
        audit.equal(set(steady['sources']), {'before', 's1', 'r5'}, 'steady/source-keys')
        for key, expected in (('before', args.before_source), ('s1', args.s1_source), ('r5', args.source)):
            audit.source(steady['sources'][key], expected, 'steady/' + key)
        audit.source(cold['source'], args.source, 'cold/source')
        audit.equal(cold['source'], steady['sources']['r5'], 'cold-steady/full-source-identity')
        audit.equal(cold['binaries'], steady['binaries']['r5'], 'cold-steady/full-binary-manifest')
        for value, label in ((steady, 'steady'), (cold, 'cold'), (summary, 'report-steady'), (single, 'report-cold')):
            audit.equal(str(value.get('workflow', {}).get('runId')), args.run_id, label + '/expected-run')
            audit.equal(value.get('workflow'), steady.get('workflow'), label + '/same-workflow-attempt')
        audit.equal(summary.get('sources'), steady['sources'], 'report-steady/source-identity')
        audit.equal(single.get('source'), cold['source'], 'report-cold/source-identity')
        harness = steady['harness']
        common_digest = steady['binaries']['r5'].get(harness)
        audit.require(isinstance(common_digest, str) and DIGEST.fullmatch(common_digest) is not None, 'common-harness/known-digest')
        for key, files in steady['binaries'].items():
            audit.equal(files.get(harness), common_digest, 'common-harness/' + key)
        audit.equal(cold['binaries'].get(harness), common_digest, 'common-harness/cold')
        output['sourceBinding'] = dict(steadySources=steady['sources'], coldSource=cold['source'], workflow=steady['workflow'],
                                      commonHarness=harness, commonHarnessSha256=common_digest)
        if audit.errors:
            output['status'] = 'FAIL'
            output['notRunReason'] = 'source/workflow/harness binding failed; raw statistics not accepted'
        else:
            output['manifests'] = {population: verify_manifest(root/population, audit) for population in ('measurement', 'cold')}
            audit.equal(len(steady.get('plan', [])), 36, 'steady/planned-cases')
            audit.equal(len(steady.get('cases', [])), 36, 'steady/completed-cases')
            for plan, case in zip(steady['plan'], steady['cases']):
                name = plan['name']
                audit.equal(case.get('name'), name, name + '/steady-case-identity')
                audit.equal(case.get('exitCode'), 0, name + '/steady-exit')
                audit.equal(case.get('error'), None, name + '/steady-error')
                environment = load(inside(root/'measurement', case['folder']) / 'environment.json')
                audit.equal(environment.get('gitCommit'), steady['sources'][plan['runtime']]['commit'], name + '/steady-case-source')
                audit.equal(environment.get('gitDirty'), False, name + '/steady-case-clean')
                audit.equal(environment.get('engine'), plan['engine'].lower(), name + '/steady-case-engine')
                audit.equal(environment.get('diagnosticRecording'), plan['kind'] == 'diagnostic', name + '/steady-case-probe-profile')
            audit.equal(cold.get('plan'), cold_plan(), 'cold/exact-plan')
            audit.equal(len(cold.get('cases', [])), 12, 'cold/completed-cases')
            audit.equal(single.get('status'), 'COMPLETE', 'report-cold/status')
            audit.equal(single.get('measuredBusinessRequests'), 12, 'report-cold/requests')
            audit.equal(single.get('percentiles'), 'N/A', 'report-cold/no-invented-percentiles')
            audit.equal(single.get('capacity'), 'N/A', 'report-cold/no-capacity-claim')
            audit.equal(cold.get('atomicProbes'), True, 'cold/atomic-probe-profile')
            reports = {sample['name']: sample for sample in single['samples']}
            audit.equal(len(reports), len(single['samples']), 'report-cold/unique-samples')
            audit.equal(set(reports), {row['name'] for row in cold_plan()}, 'report-cold/exact-samples')
            for plan, case in zip(cold_plan(), cold['cases']):
                try:
                    result = verify_cold_case(root/'cold', plan, case, reports[plan['name']], args.source,
                                              cold['atomicProbes'], audit)
                    output['coldCases'].append(result)
                except (KeyError, TypeError, ValueError, OSError) as error:
                    audit.errors.append(dict(location=plan['name'], error=str(error)))
            audit.equal(len(output['coldCases']), 12, 'independent-cold/complete-cases')
            counts = Counter((row['profile'], row['engine']) for row in output['coldCases'])
            output['cohortCounts'] = {profile + '/' + engine: counts[profile, engine]
                                      for profile in ('probe-free', 'diagnostic') for engine in ('HYPERRAFT', 'JRAFT')}
            for key, count in output['cohortCounts'].items():
                audit.equal(count, 3, 'independent-cold/cohort/' + key)
            environments = [row['environment'] for row in output['coldCases']]
            for environment in environments:
                audit.equal(environment, single.get('environment'), 'cold/shared-environment')
                audit.equal(environment, summary.get('environment'), 'cold-steady/shared-environment')
            output['status'] = 'PASS' if not audit.errors else 'FAIL'
        code = 0 if output['status'] == 'PASS' else 1
    except (KeyError, TypeError, ValueError, OSError) as error:
        output.update(status='ERROR', fatalError=str(error))
        code = 2
    output.update(checksPassed=audit.passed, failures=audit.errors, exitCode=code)
    path = Path(args.output)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(output, indent=2, ensure_ascii=False, default=lambda value: sorted(value) if isinstance(value, set) else str(value)) + '\n')
    print(json.dumps(dict(status=output['status'], evidenceClass=output['evidenceClass'], checksPassed=audit.passed,
                         failures=len(audit.errors), coldCases=len(output['coldCases']), output=str(path), exitCode=code)))
    return code


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('raw', 'report', 'run-id', 'source', 'output'):
        parser.add_argument('--' + key, required=True)
    parser.add_argument('--before-source', default=BEFORE)
    parser.add_argument('--s1-source', default=S1)
    parser.add_argument('--fixture', action='store_true')
    sys.exit(main(parser.parse_args()))
