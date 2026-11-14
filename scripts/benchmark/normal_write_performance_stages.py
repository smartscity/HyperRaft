#!/usr/bin/env python3
"""Qualify the five sequential write-path changes against their complete checkpoints.

This dated experiment owns only pins, matrix and evidence qualification. Shared
execution/reduction functions retain their existing correctness and timing rules;
no historical experiment globals or reports are altered."""
import argparse
import hashlib
import json
import os
import subprocess
import shutil
import tempfile
from collections import defaultdict
from pathlib import Path
import re

from execution import source_snapshot
from normal_five_changes import Experiment, compatibility, execute, manifest, reduce_output, schedule, validate_case
from normal_path_breakdown import analyze as path_analysis
from normal_repeated_analysis import distribution
from normal_send_path_analysis import read, summarize
from normal_single_write import run as single_run
from normal_path_optimization import (qualify_final_source,
    require_native_settings as historical_native_settings, validate_cold_population)
import normal_write_source_qualification as source_evidence
import normal_write_retirement_qualification as retirement_evidence
import normal_write_test_configuration as test_configuration
import normal_write_window_qualification as window_evidence
from normal_outbound_publication import analyze as outbound_analysis, summarize as outbound_summary
from normal_write_compare import binaries, require_matching_dependencies
from plan import read_json, write_json

REPOSITORY = Path(__file__).resolve().parents[2]
REQUEST = REPOSITORY / 'docs/benchmark/dispatch/2026-11-14-write-performance-stages.json'
# r5 is the shared executor's final-runtime schema key, not another R5 change.
VARIANTS = (
    ('H_BEFORE', 'before', 'HYPERRAFT', 'SHARED', 2),
    ('H_A1', 'a1', 'HYPERRAFT', 'SHARED', 2),
    ('H_BUFFERS', 'buffers', 'HYPERRAFT', 'SHARED', 2),
    ('H_C1', 'c1', 'HYPERRAFT', 'SHARED', 2),
    ('H_A2', 'a2', 'HYPERRAFT', 'SHARED', 2),
    ('H_NOTICE', 'notice', 'HYPERRAFT', 'SHARED', 2),
    ('H_AFTER', 'r5', 'HYPERRAFT', 'SHARED', 2),
    ('JRAFT', 'r5', 'JRAFT', 'SHARED', 2),
)
EXPERIMENT = Experiment(VARIANTS, admission=True, align_jraft=True, send_path=True,
                        jvm_options=('-Dbenchmark.accountCodec=LEGACY', '-Dbenchmark.replication.windowAlignment=EFFECTIVE_V1'),
                        observe_fixed=False, fixture_window=2,
                        budget_seconds=7200, explicit_order=(
                            (0, 1, 2, 3, 4, 5, 6, 7),
                            (4, 5, 6, 7, 0, 1, 2, 3),
                            (3, 7, 2, 6, 1, 5, 0, 4)))
CODEC_EXPERIMENT = Experiment((
    ('H_SBE', 'r5', 'HYPERRAFT', 'SHARED', 2),
    ('J_SBE', 'r5', 'JRAFT', 'SHARED', 2)), align_jraft=True,
    kinds=('fixed-default', 'fixed-history'), budget_seconds=1260,
    jvm_options=('-Dbenchmark.accountCodec=SBE', '-Dbenchmark.replication.windowAlignment=EFFECTIVE_V1'),
    payload_bytes=32, observe_fixed=False, fixture_window=2,
    explicit_order=((0, 1), (1, 0), (0, 1)))
BASELINE = 'c61ec77c4c78f4c81acca74680f715533ad7de3d'
STAGE_ORDER = ('A1', 'B', 'C1', 'A2', 'D')
INCREMENTAL_ORDER = ('A1', 'B', 'C1', 'A2', 'D1', 'D2')
ACCEPTANCE = dict(metric='probe-free E2E', concurrency=64,
                  meanRatioAtMost=0.5, p99RatioAtMost=1.0)
ANALYSIS_FILES = ('pipeline-paths.json', 'pipeline-deep-summary.json',
                  'delivery-barriers.json', 'outbound-publication.json')
CHECKPOINT_KEYS = ('before', 'a1', 'buffers', 'c1', 'a2', 'notice', 'r5', 'jraft-aligned')


def analysis_digests(report):
    return {name: hashlib.sha256((report / name).read_bytes()).hexdigest() for name in ANALYSIS_FILES}


def require_analysis_digests(report, summary):
    if summary.get('analysisDigests') != analysis_digests(report):
        raise ValueError('qualified sidecar digests differ or are missing')


def request():
    value = read_json(REQUEST)
    expected = dict(experiment='normal-write-performance-stages',
                    cases=96, primaryCases=84, steadyCases=72, coldCases=12, codecCases=12,
                    budgetSeconds=9060,
                    budgets=dict(steadySeconds=7200, codecSeconds=1260, coldSeconds=600),
                    stageOrder=list(STAGE_ORDER), incrementalOrder=list(INCREMENTAL_ORDER),
                    primaryCodec='ACCOUNT_V1', codecComparison='ACCOUNT_SBE_V1',
                    automaticRetry=False, revision=3, acceptance=ACCEPTANCE,
                    replicationPolicy=source_evidence.WINDOW_POLICY,
                    observabilityPolicy=source_evidence.OBSERVATION)
    if any(value.get(key) != item for key, item in expected.items()):
        raise ValueError('explicit five-stage request does not match its matrix')
    if set(value.get('checkpoints', {})) != {'before', 'a1', 'buffers', 'c1', 'a2', 'notice', 'r5'}:
        raise ValueError('all seven complete runtime checkpoints must be pinned')
    if any(not isinstance(sha, str) or len(sha) != 40 or sha == '0' * 40
           or any(c not in '0123456789abcdef' for c in sha)
           for sha in value['checkpoints'].values()):
        raise ValueError('checkpoint must be a non-placeholder full commit SHA')
    source_evidence.distinct_pins(value['checkpoints'])
    if value['checkpoints']['before'] != BASELINE:
        raise ValueError('the approved baseline cannot be replaced')
    if not isinstance(value.get('codecSchemaSha256'), str) or not re.fullmatch(
            r'[a-f0-9]{64}', value['codecSchemaSha256']) or value['codecSchemaSha256'] == '0' * 64:
        raise ValueError('the exact account SBE schema digest must be pinned')
    return value


def require_native_settings(engine, kind, native):
    historical_native_settings(engine, kind, native, durability=source_evidence.DURABILITY, replication_window=2)
    require_replication_policy(engine, native)
    observe = kind == 'diagnostic'
    expected = (dict(enabled=observe, jvmMetrics=False, listenerBound=observe)
                if engine == 'HYPERRAFT' else dict(enableMetrics=False))
    actual = native.get('observability')
    if not isinstance(actual, list) or len(actual) != 3 or any(node != expected for node in actual):
        raise ValueError(engine + ' effective native observability mismatch')


def require_replication_policy(engine, native):
    common = dict(mode='EFFECTIVE_V1', requestedEffectiveWindow=2,
                  observedDataWindow='NOT_MEASURED_IN_CASE')
    if engine == 'HYPERRAFT':
        expected = dict(common, nativeConfiguredWindow=2, sourceDerivedDataWindow=2, nativeInflightByteBudget=98304)
        policies = native.get('replicationPolicy')
        if not isinstance(policies, list) or len(policies) != 3 or any(value != expected for value in policies):
            raise ValueError('HyperRaft effective replication policy mismatch')
    else:
        expected = dict(common, nativeConfiguredWindow=1, sourceDerivedDataWindow=2, appendBodyThreshold=49152,
            appendBodyThresholdScope='data bytes checked before adding the next entry; not a hard wire-byte limit',
            snapshotCopyByteLimit=49152)
        if native.get('replicationPolicy') != expected or native.get('maxBodySize') != 49152:
            raise ValueError('JRaft effective replication policy or append-body threshold mismatch')


def require_cold_observability(engine, native):
    require_replication_policy(engine, native)
    expected = (dict(enabled=False, jvmMetrics=False, listenerBound=False)
                if engine == 'HYPERRAFT' else dict(enableMetrics=False))
    actual = native.get('observability')
    if not isinstance(actual, list) or len(actual) != 3 or any(node != expected for node in actual):
        raise ValueError(engine + ' effective cold observability mismatch')
    if engine == 'JRAFT':
        historical_native_settings(engine, 'diagnostic', native)


def require_observer_commands(receipt, cold=False):
    plan = receipt.get('plan', [])
    cases = receipt.get('cases', [])
    if not plan or len(plan) != len(cases):
        raise ValueError('complete observer command population required')
    for cell, case in zip(plan, cases):
        diagnostic = cell.get('profile' if cold else 'kind') == 'diagnostic'
        command = case.get('command', [])
        for flag, value in (('benchmark.replication.requests', '2'),
                            ('benchmark.replication.windowAlignment', 'EFFECTIVE_V1')):
            if [arg for arg in command if arg.startswith('-D'+flag+'=')] != ['-D'+flag+'='+value]:
                raise ValueError('explicit effective replication window command mismatch')
        flags = [arg for arg in command if arg.startswith('-Dbenchmark.observe=')]
        if flags != ['-Dbenchmark.observe=' + str(diagnostic).lower()]:
            raise ValueError('explicit per-profile observer command mismatch')
        if not diagnostic and any(arg.startswith('-javaagent:') or
                (arg.startswith(('-Dhyperraft.diagnostics=', '-Dbenchmark.')) and
                 arg.endswith('=true') and ('Probes=' in arg or 'diagnostics=' in arg))
                for arg in command):
            raise ValueError('acceptance population must be agent-free')


def source_qualification():
    window_evidence.require_source_review(window_evidence.SOURCE_REVIEW)
    return source_evidence.qualify(REPOSITORY, request()['checkpoints'])


def require_source_qualification(proof):
    return source_evidence.require(REPOSITORY, request()['checkpoints'], proof)


def require_codec_metadata(result, codec):
    """Keep the primary old encoding and the matched SBE representation distinct."""
    metadata = result.get('accountCodec')
    if not isinstance(metadata, dict) or metadata.get('codec') != codec:
        raise ValueError('missing or mismatched account codec metadata')
    if metadata.get('requestBytes') != (29 if codec == 'LEGACY' else 32):
        raise ValueError('account request byte length mismatch')
    if codec == 'LEGACY' and metadata != dict(codec='LEGACY', schemaId=0, schemaVersion=1,
            schemaSha256='N/A', requestBytes=29, resultBytes=41):
        raise ValueError('legacy account byte contract mismatch')
    if codec == 'SBE':
        expected = dict(codec='SBE', schemaId=4201, schemaVersion=1,
                        schemaSha256=request()['codecSchemaSha256'], requestBytes=32, resultBytes=41)
        if metadata != expected:
            raise ValueError('account SBE schema or byte contract mismatch')
    return metadata


def require_codec_commands(receipt, codec):
    """Qualify the actual JVM selection, including the agent-free SBE control."""
    for case in receipt.get('cases', []):
        command = case.get('command', [])
        choices = [argument for argument in command if argument.startswith('-Dbenchmark.accountCodec=')]
        if choices != ['-Dbenchmark.accountCodec=' + codec]:
            raise ValueError('each child must explicitly select exactly one account codec')
        if codec == 'SBE' and any(argument.startswith('-javaagent:') or
                argument in ('-Dhyperraft.diagnostics=true', '-Dbenchmark.normalWriteProbes=true',
                             '-Dbenchmark.sendPathProbes=true', '-Dbenchmark.atomicWriteProbes=true')
                for argument in command):
            raise ValueError('matched SBE population must be agent-free')


def roots(filename):
    values = {key: Path(value).resolve() for key, value in read_json(filename).items()}
    pins = request()['checkpoints']
    if set(values) != set(pins):
        raise ValueError('complete checkpoint roots are required')
    for key, root in values.items():
        if key != 'r5' and source_snapshot(root)['commit'] != pins[key]:
            raise ValueError('unpinned complete runtime: ' + key)
    if values['r5'] != REPOSITORY:
        raise ValueError('the common harness must come from the final qualified checkout')
    qualify_final_source(pins['r5'])
    return values


def qualification(runtime_roots=None):
    pins = request()['checkpoints']
    proof = dict(checkpoints=pins, sourceQualification=source_qualification(), finalProductionUnchanged=True,
                 allowedFinalChanges=qualify_final_source(pins['r5']))
    if runtime_roots is None:
        proof['source'] = source_snapshot(REPOSITORY)
    else:
        proof['sources'] = {key: source_snapshot(root) for key, root in runtime_roots.items()}
    return proof


def require_qualification(receipt, cold=False):
    proof = receipt.get('runtimeQualification', {})
    pins = request()['checkpoints']
    require_source_qualification(proof.get('sourceQualification'))
    field = 'source' if cold else 'sources'
    if (proof.get('checkpoints') != pins or proof.get('finalProductionUnchanged') is not True
            or proof.get(field) != receipt[field]):
        raise ValueError('missing or mismatched runtime qualification proof')
    allowed = ('docs/', 'scripts/benchmark/', '.github/workflows/', 'hyperraft-benchmark/')
    changes = proof.get('allowedFinalChanges')
    if not isinstance(changes, list) or any(
            not name.startswith(allowed) or name.endswith(('.gradle', '.gradle.kts'))
            for name in changes):
        raise ValueError('unqualified final production/build changes')
    measured = receipt['source'] if cold else receipt['sources']['r5']
    if changes != source_evidence.final_changes(REPOSITORY, pins['r5'], measured.get('commit')):
        raise ValueError('saved final-source change list differs from measured Git objects')
    sources = [receipt['source']] if cold else list(receipt['sources'].values())
    if any(source.get('dirty') is not False for source in sources):
        raise ValueError('qualified runtime source must be clean')
    if not cold and (set(receipt['sources']) != set(pins) or any(
            receipt['sources'][key].get('commit') != sha
            for key, sha in pins.items() if key != 'r5')):
        raise ValueError('unpinned complete runtime in qualification proof')


def require_binary_contract(receipt):
    """Independently verify the common harness and external jars in archived evidence."""
    pins = request()['checkpoints']
    binaries = receipt.get('binaries', {})
    harness = receipt.get('harness')
    if (set(receipt['sources']) != set(pins) or set(binaries) != set(pins)
            or not isinstance(harness, str)
            or not Path(harness).name.startswith('hyperraft-benchmark-')):
        raise ValueError('incomplete runtime or common harness manifest')
    hashes = {files.get(harness) for files in binaries.values()}
    if len(hashes) != 1 or None in hashes:
        raise ValueError('different or missing common harness digest')
    for files in binaries.values():
        names = [Path(path).name for path in files]
        if (len(set(names)) != len(names)
                or not any(name.startswith('hyperraft-runtime-') for name in names)
                or not any(name.startswith('hyperraft-storage-') for name in names)
                or any(not isinstance(digest, str) or len(digest) != 64
                       or any(character not in '0123456789abcdef' for character in digest)
                       for digest in files.values())):
            raise ValueError('invalid complete runtime binary manifest')
        require_matching_dependencies(binaries['r5'], files)


def require_source_provenance(root, receipt):
    saved = read_json(root / 'provenance/checkpoint-qualification.json')
    expected = receipt['runtimeQualification']
    if (saved.get('pins') != expected['checkpoints'] or
            saved.get('sourceQualification') != expected['sourceQualification'] or
            saved.get('finalProductionUnchanged') is not True or
            saved.get('allowedFinalChanges') != expected['allowedFinalChanges']):
        raise ValueError('checkpoint source provenance differs from measured qualification')
    return saved['sourceQualification']


def require_steady_terminal(output):
    """Check the linked steady artifact before accepting or starting cold work."""
    receipt = read_json(output / 'receipt.json')
    require_qualification(receipt)
    require_source_provenance(output.parent, receipt)
    require_codec_commands(receipt, 'LEGACY')
    require_observer_commands(receipt)
    plan = schedule(EXPERIMENT)
    if (receipt.get('status') != 'COMPLETE' or receipt.get('plan') != plan
            or len(receipt.get('cases', [])) != len(plan)
            or receipt.get('sources') != receipt.get('finalSources')
            or receipt.get('binaries') != receipt.get('finalBinaries')
            or receipt.get('wallSeconds', float('inf')) > EXPERIMENT.budget_seconds
            or any(source.get('dirty') is not False for source in receipt['sources'].values())):
        raise ValueError('incomplete steady artifact for cold comparison')
    if any(case.get('name') != cell['name'] or case.get('exitCode') != 0 or case.get('error')
           for case, cell in zip(receipt['cases'], plan)):
        raise ValueError('failed steady case for cold comparison')
    if read_json(output / 'manifest.json') != manifest(output):
        raise ValueError('steady artifact digest mismatch')
    require_binary_contract(receipt)
    qualified = output / 'summary.json'
    if not qualified.is_file():
        raise ValueError('steady deep validation has not completed')
    summary = read_json(qualified)
    if (summary.get('structuralQualification') != validation_stamp(output)
            or summary.get('sources') != receipt['sources']
            or summary.get('workflow') != receipt['workflow']):
        raise ValueError('steady deep validation is not bound to this artifact')
    return receipt


def validation_stamp(output):
    """Bind completed correlation/partition validation to the immutable raw manifest."""
    return dict(schema=1, status='PASS',
                manifestSha256=hashlib.sha256((output / 'manifest.json').read_bytes()).hexdigest(),
                cases=len(schedule(EXPERIMENT)), diagnosticRequestsPerVariant=6144,
                variants=[variant for variant, *_ in VARIANTS])


def validate(output, report):
    receipt = read_json(output / 'receipt.json')
    if receipt['wallSeconds'] > EXPERIMENT.budget_seconds:
        raise ValueError('write-performance-stages measurement budget exceeded')
    require_qualification(receipt)
    require_source_provenance(output.parent, receipt)
    require_binary_contract(receipt)
    require_codec_commands(receipt, 'LEGACY')
    require_observer_commands(receipt)
    summary = reduce_output(output, experiment=EXPERIMENT, write_summary=False)
    for key, sha in request()['checkpoints'].items():
        if key != 'r5' and summary['sources'][key]['commit'] != sha:
            raise ValueError('unpinned measured runtime: ' + key)
    for case in summary['samples']:
        filename = 'account.json' if case['kind'] == 'diagnostic' else 'matrix.json'
        result = read_json(output / case['folder'] / filename)
        require_codec_metadata(result, 'LEGACY')
        native = result['nativeSettings']
        require_native_settings(case['engine'], case['kind'], native)
    deep, paths = {}, {}
    for variant, _, _, _, _ in VARIANTS:
        cases = [case for case in summary['samples']
                 if case['kind'] == 'diagnostic' and case['variant'] == variant]
        samples = [read(output / case['folder'], require_ack=True, allow_retry_unknown=True,
                        allow_multi_flight=True, allow_initial_unknown=True)
                   for case in cases]
        if len(samples) != 3 or any(sample['count'] != 2048 for sample in samples):
            raise ValueError('incomplete correlated checkpoint cohort: ' + variant)
        deep[variant] = summarize(samples)
        if variant != 'JRAFT':
            if any(not isinstance(sample.get('flightAudit'), list) for sample in samples):
                raise ValueError('effective-W2 diagnostic reconstruction needs flight identity evidence')
            deep[variant]['flightAudit'] = [dict(folder=case['folder'], observations=sample['flightAudit'])
                for case, sample in zip(cases, samples)]
            deep[variant]['flightAuditScope'] = 'Observed overlapping flights; not additive or exclusive release causation'
            deep[variant]['observationCoverage'] = [dict(folder=case['folder'], **sample['observationCoverage'])
                for case, sample in zip(cases, samples)]
        costs, unknown = defaultdict(list), []
        for case in cases:
            detail = path_analysis(output / case['folder'], allow_retry_unknown=True)
            unknown.extend(dict(folder=case['folder'], requestId=rid)
                           for rid in detail['unknownFirstAckAttemptRequests'])
            for key, values in detail['values'].items():
                costs[key].extend(values)
            requests = {row['requestId']: row for row in map(json.loads,
                (output / case['folder'] / 'request-stages.jsonl').read_text().splitlines())}
            if len(requests) != detail['count']:
                raise ValueError('incomplete same-request admission/first-send population')
            for row, before_send in zip(detail['requests'], detail['values']['phase9.beforeSend']):
                costs['admissionAndFirstSend'].append(
                    requests[row['requestId']]['stages']['admission'] + before_send)
        paths[variant] = {key: distribution(values) for key, values in costs.items()}
        paths[variant]['coverage'] = dict(totalRequests=6144,
                                          unknownFirstAckAttemptRequests=unknown)
    from normal_delivery_barriers import analyze as delivery_barriers
    barriers, outbound, retirement = {}, {}, {}
    for variant, *_ in VARIANTS:
        cases = [case for case in summary['samples']
                 if case['kind'] == 'diagnostic' and case['variant'] == variant]
        barriers[variant] = [delivery_barriers(output / case['folder']) for case in cases]
        if variant != 'JRAFT':
            retirement[variant] = [retirement_evidence.wait_detail(output / case['folder'], barrier, 2048)
                for case, barrier in zip(cases, barriers[variant])]
        observed = [outbound_analysis(output / case['folder']) for case in cases]
        outbound[variant] = dict(cases=observed, pooled=outbound_summary(observed))
    report.mkdir(parents=True, exist_ok=True)
    write_json(report / 'delivery-barriers.json', barriers)
    write_json(report / 'pipeline-deep-summary.json', deep)
    write_json(report / 'pipeline-paths.json', paths)
    write_json(report / 'outbound-publication.json', outbound)
    summary['analysisDigests'] = analysis_digests(report)
    summary['structuralQualification'] = validation_stamp(output)
    summary['experiment'] = request()['experiment']
    summary['stageOrder'] = list(STAGE_ORDER)
    summary['incrementalOrder'] = list(INCREMENTAL_ORDER)
    summary['accountCodec'] = 'LEGACY'
    summary['observabilityPolicy'] = source_evidence.OBSERVATION
    summary['retirementOperationQualification'] = retirement
    write_json(report / 'pipeline-summary.json', summary)
    write_json(output / 'summary.json', summary)
    return summary


def validate_cold(output, report):
    cold = read_json(output / 'receipt.json')
    require_qualification(cold, cold=True)
    require_codec_commands(cold, 'LEGACY')
    require_observer_commands(cold, cold=True)
    steady = require_steady_terminal(output.parent / 'measurement')
    if (cold['source'] != steady['sources']['r5']
            or cold['binaries'] != steady['binaries']['r5']
            or cold['workflow'] != steady['workflow']):
        raise ValueError('cold/steady final source, harness or workflow mismatch')
    summary = validate_cold_population(output, report, replication_window=2)
    for case in summary['samples']:
        result = read_json(output / case['folder'] / 'single.json')
        require_codec_metadata(result, 'LEGACY')
        # Single-write uses the Account target, not the fixed Matrix projection.
        if case['profile'] == 'diagnostic':
            require_native_settings(case['engine'], 'diagnostic', result['nativeSettings'])
        else:
            require_cold_observability(case['engine'], result['nativeSettings'])
        if case['profile'] == 'diagnostic' and case['engine'] == 'HYPERRAFT':
            case['atomicRetirementQualification'] = retirement_evidence.atomic_finish(
                output / case['folder'], request()['checkpoints']['r5'])
    write_json(report / 'single-summary.json', summary)
    return summary


def validate_codec(output, report):
    """Qualify twelve agent-free final-H/J SBE cases without stage attribution."""
    steady = require_steady_terminal(output.parent / 'measurement')
    receipt = read_json(output / 'receipt.json')
    require_codec_commands(receipt, 'SBE')
    require_observer_commands(receipt)
    if (receipt.get('wallSeconds', float('inf')) > CODEC_EXPERIMENT.budget_seconds
            or receipt.get('sources') != {'r5': steady['sources']['r5']}
            or receipt.get('binaries') != {'r5': steady['binaries']['r5']}
            or receipt.get('harness') != steady['harness']
            or receipt.get('workflow') != steady['workflow']):
        raise ValueError('SBE comparison source, harness, workflow or budget mismatch')
    summary = reduce_output(output, experiment=CODEC_EXPERIMENT, write_summary=False)
    identities = []
    for case in summary['samples']:
        result = read_json(output / case['folder'] / 'matrix.json')
        identities.append(require_codec_metadata(result, 'SBE'))
        require_native_settings(case['engine'], case['kind'], result['nativeSettings'])
    if len(identities) != 12 or any(value != identities[0] for value in identities):
        raise ValueError('both engines require the same complete SBE representation')
    summary.update(accountCodec=identities[0], observabilityPolicy=source_evidence.OBSERVATION, structuralQualification=dict(
        schema=1, status='PASS', cases=12, diagnosticCases=0,
        manifestSha256=hashlib.sha256((output / 'manifest.json').read_bytes()).hexdigest()))
    report.mkdir(parents=True, exist_ok=True)
    write_json(report / 'codec-summary.json', summary)
    write_json(output / 'summary.json', summary)
    return summary


def validate_all(root, report):
    receipt = require_steady_terminal(root / 'measurement')
    require_archive_preflight(root / 'provenance/archive-preflight.json')
    test_configuration.require(root / 'provenance')
    window_evidence.require(root / 'provenance/native-window-qualification',
        receipt['sources']['r5'], receipt['binaries']['r5'], receipt['harness'])
    require_checkpoint_fixtures(root / 'provenance/checkpoint-fixtures', receipt)
    retirement_evidence.require(root / 'provenance/atomic-retirement-fixture',
        receipt['sources']['r5'], request()['checkpoints']['r5'], receipt['binaries']['r5'][receipt['harness']])
    require_native_publication_proof(root / 'provenance/normal-publication-fixtures',
                                     receipt['binaries']['r5'][receipt['harness']])
    primary = validate(root / 'measurement', report)
    codec = validate_codec(root / 'codec', report)
    cold = validate_cold(root / 'cold', report)
    receipts = [read_json(root / name / 'receipt.json') for name in ('measurement', 'codec', 'cold')]
    if sum(receipt['wallSeconds'] for receipt in receipts) > request()['budgetSeconds']:
        raise ValueError('combined 96-case measurement budget exceeded')
    return dict(status='PASS', primaryCases=len(primary['samples'])+len(cold['samples']),
                steadyCases=len(primary['samples']), codecCases=len(codec['samples']),
                coldCases=len(cold['samples']), caseCount=96, timingBudgetSeconds=9060,
                measuredCaseWallSeconds=sum(receipt['wallSeconds'] for receipt in receipts),
                performanceTarget='NOT_EVALUATED_BY_EXECUTION_VALIDATOR')


def require_archive_preflight(path):
    """Require the full transport prerequisite, without calling it measurement."""
    from evidence_log_archive import DEFAULT, PERFORMANCE_LIMITS, WRITE_PERFORMANCE
    if path.is_symlink():
        raise ValueError('linked archive preflight receipt')
    proof = read_json(path)
    expected = dict(status='PASS', purpose='SYNTHETIC_TRANSPORT_ONLY', timedCases=0,
                    profile='write-performance-v1', matrixPaths=dict(measurement=72, codec=12, cold=12),
                    fullCapacityPreflight=True, payloadBytes=257 * 1024**2,
                    restoredFilesVerified=True, completeEndVerified=True)
    header = proof.get('archive', {})
    digests = [proof.get('payloadSha256'), proof.get('logSha256'),
               header.get('archiveSha256'), header.get('manifestSha256')]
    if (any(proof.get(key) != value for key, value in expected.items())
            or any(not isinstance(value, str) or not re.fullmatch(r'[a-f0-9]{64}', value)
                   or value == '0' * 64 for value in digests)
            or header.get('purpose') != WRITE_PERFORMANCE or header.get('codec') != 'ustar.xz'
            or not isinstance(header.get('archiveBytes'), int)
            or not DEFAULT.compressed < header['archiveBytes'] <= PERFORMANCE_LIMITS.compressed
            or not isinstance(header.get('rawBytes'), int)
            or not expected['payloadBytes'] <= header['rawBytes'] <= PERFORMANCE_LIMITS.total
            or not isinstance(proof.get('logBytes'), int)
            or not header['archiveBytes'] < proof['logBytes'] <= PERFORMANCE_LIMITS.log):
        raise ValueError('missing complete 96-path full-capacity archive preflight')
    return proof


def require_native_publication_proof(root, harness_digest):
    """Bind actual agent/native correctness evidence to the common harness bytes."""
    if any(path.is_symlink() for path in (root, root / 'publication.json', root / 'stages.jfr')):
        raise ValueError('linked native publication evidence')
    proof = read_json(root / 'publication.json')
    expected = dict(status='PASS', purpose='NATIVE_AGENT_CORRECTNESS_ONLY', timedCases=0,
                    messages=4, claimCommits=2, positiveOffers=2, bothEncodingRepresentations=True,
                    receiverBytesMatched=True, crossThreadIdentityVerified=True)
    if (any(proof.get(key) != value for key, value in expected.items())
            or proof.get('recordingSha256') != hashlib.sha256((root / 'stages.jfr').read_bytes()).hexdigest()
            or proof.get('harnessSha256') != harness_digest):
        raise ValueError('real publication fixture or current common harness proof mismatch')
    return proof


def qualify(runtime_roots, output, data):
    source_qualification()
    test_configuration.require(output.parent)
    harnesses = list((runtime_roots['r5'] / 'hyperraft-benchmark/build/install/hyperraft-benchmark/lib')
                     .glob('hyperraft-benchmark-*.jar'))
    if len(harnesses) != 1:
        raise ValueError('one final common harness is required')
    require_native_publication_proof(
        runtime_roots['r5'] / 'hyperraft-benchmark/build/normal-publication-fixtures',
        hashlib.sha256(harnesses[0].read_bytes()).hexdigest())
    sources = {key: source_snapshot(root) for key, root in runtime_roots.items()}
    binary_map = {key: binaries(root, harnesses[0])[1] for key, root in runtime_roots.items()}
    window_evidence.require(output.parent / 'native-window-qualification',
        sources['r5'], binary_map['r5'], str(harnesses[0]))
    native_files = list((runtime_roots['r5'] / 'hyperraft-benchmark/build/single-write-fixtures/HYPERRAFT')
                        .glob('*/single.json'))
    if len(native_files) != 1:
        raise ValueError('one fresh final native atomic first-write fixture required')
    retirement_evidence.preserve(native_files[0].parent, output.parent / 'atomic-retirement-fixture',
        sources['r5'], request()['checkpoints']['r5'], binary_map['r5'][str(harnesses[0])])
    compatibility(runtime_roots, output, data, EXPERIMENT)
    results = checkpoint_fixture_results(output, sources)
    if (sources != {key: source_snapshot(root) for key, root in runtime_roots.items()}
            or binary_map != {key: binaries(root, harnesses[0])[1] for key, root in runtime_roots.items()}):
        raise ValueError('checkpoint source or binary changed during compatibility')
    write_json(output / 'qualification.json', dict(status='PASS', purpose='COMMON_HARNESS_CORRECTNESS_ONLY',
        timedCases=0, fixtureCases=8, requestsPerEngine=128, sources=sources, binaries=binary_map,
        harness=str(harnesses[0]), results=results,
        workflow=dict(runId=os.environ.get('GITHUB_RUN_ID'), attempt=os.environ.get('GITHUB_RUN_ATTEMPT'))))
    write_json(output / 'manifest.json', checkpoint_manifest(output))


def checkpoint_manifest(output):
    from evidence_log_archive import allowed_checkpoint_fixture
    if output.is_symlink():
        raise ValueError('linked checkpoint fixture root')
    for path in output.rglob('*'):
        if path.is_symlink() or (path.is_file() and not allowed_checkpoint_fixture(path.relative_to(output).parts)):
            raise ValueError('unapproved checkpoint fixture evidence')
    return manifest(output)


def checkpoint_fixture_results(output, sources):
    """Revalidate all eight native cohorts; temporary copies protect original bytes."""
    results = {}
    for key in CHECKPOINT_KEYS:
        files = list((output / key).glob('*/account.json'))
        if len(files) != 1:
            raise ValueError('missing checkpoint compatibility fixture: ' + key)
        folder = files[0].parent
        engine = 'JRAFT' if key == 'jraft-aligned' else 'HYPERRAFT'
        source = sources['r5' if key == 'jraft-aligned' else key]
        with tempfile.TemporaryDirectory(prefix='checkpoint-fixture-') as temporary:
            copy = Path(temporary) / 'raw'
            shutil.copytree(folder, copy)
            validate_case(copy, dict(kind='diagnostic', engine=engine, history='SHARED', window=2),
                          source, expected=128, admission=True)
            for name in ('stage-summary.json', 'request-stages.jsonl'):
                if (copy / name).read_bytes() != (folder / name).read_bytes():
                    raise ValueError('checkpoint raw correlation sidecar differs: ' + key)
        require_codec_metadata(read_json(files[0]), 'LEGACY')
        require_native_settings(engine, 'diagnostic', read_json(files[0])['nativeSettings'])
        if '[Byte Buddy] ERROR' in (output / (key + '.log')).read_text(errors='replace'):
            raise ValueError('checkpoint probe transform failed: ' + key)
        print(f'{key}: validating complete deep checkpoint fixture', flush=True)
        send_detail = read(folder, require_ack=True, allow_retry_unknown=True,
                           allow_multi_flight=True, allow_initial_unknown=True)
        if send_detail['count'] != 128:
            raise ValueError('send/ACK compatibility failed: ' + key)
        if path_analysis(folder, allow_retry_unknown=True)['count'] != 128:
            raise ValueError('path partition compatibility failed: ' + key)
        publication = outbound_analysis(folder)
        if key != 'jraft-aligned' and publication.get('count') != 128:
            raise ValueError('actual-publication compatibility failed: ' + key)
        from normal_delivery_barriers import analyze as delivery_barriers
        barrier = delivery_barriers(folder)
        if key != 'jraft-aligned' and (barrier.get('status') != 'PASS' or barrier.get('count') != 128):
            raise ValueError('delivery barrier compatibility failed: ' + key)
        detail = (retirement_evidence.wait_detail(folder, barrier, 128)
                  if key != 'jraft-aligned' else dict(status='N/A'))
        results[key] = dict(status='PASS', requests=128, actualPublication=publication['status'],
                            deliveryBarriers=barrier['status'], retirementOperations=detail)
        if key != 'jraft-aligned':
            results[key]['sendObservationCoverage'] = send_detail['observationCoverage']
    if any(p.is_file() and p.stat().st_size for p in (output / 'native-logs').rglob('*')):
        raise ValueError('checkpoint native-signal diagnostic interference')
    return results


def require_checkpoint_fixtures(output, receipt):
    actual = checkpoint_manifest(output)
    if read_json(output / 'manifest.json') != actual:
        raise ValueError('checkpoint fixture original manifest mismatch')
    proof = read_json(output / 'qualification.json')
    expected = dict(status='PASS', purpose='COMMON_HARNESS_CORRECTNESS_ONLY', timedCases=0,
                    fixtureCases=8, requestsPerEngine=128)
    if (any(proof.get(key) != value for key, value in expected.items())
            or any(proof.get(key) != receipt.get(key) for key in ('sources', 'binaries', 'harness', 'workflow'))):
        raise ValueError('checkpoint fixture/common measurement identity mismatch')
    if proof.get('results') != checkpoint_fixture_results(output, receipt['sources']):
        raise ValueError('checkpoint fixture correlation results differ')
    return proof


def require_timing_prerequisites(runtime_roots, output):
    """Recheck the exact qualified runtime bundles before issuing any timed case."""
    provenance = output.parent / 'provenance'
    require_archive_preflight(provenance / 'archive-preflight.json')
    test_configuration.require(provenance)
    harnesses = list((runtime_roots['r5'] / 'hyperraft-benchmark/build/install/hyperraft-benchmark/lib')
                     .glob('hyperraft-benchmark-*.jar'))
    if len(harnesses) != 1:
        raise ValueError('one final common harness is required before timing')
    harness = str(harnesses[0])
    receipt = dict(harness=harness,
        sources={key: source_snapshot(root) for key, root in runtime_roots.items()},
        binaries={key: binaries(root, harnesses[0])[1] for key, root in runtime_roots.items()},
        workflow=dict(runId=os.environ.get('GITHUB_RUN_ID'), attempt=os.environ.get('GITHUB_RUN_ATTEMPT')))
    window_evidence.require(provenance / 'native-window-qualification',
        receipt['sources']['r5'], receipt['binaries']['r5'], harness)
    require_checkpoint_fixtures(provenance / 'checkpoint-fixtures', receipt)
    retirement_evidence.require(provenance / 'atomic-retirement-fixture',
        receipt['sources']['r5'], request()['checkpoints']['r5'], receipt['binaries']['r5'][harness])
    require_native_publication_proof(provenance / 'normal-publication-fixtures', receipt['binaries']['r5'][harness])
    return receipt


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['request', 'correctness-build', 'compatibility', 'run', 'validate',
                                           'cold', 'validate-cold', 'codec', 'validate-codec', 'validate-all'])
    for name in ('roots', 'output', 'data-root', 'report'):
        parser.add_argument('--' + name, type=Path)
    args = parser.parse_args()
    if args.action == 'request':
        print(request())
    elif args.action == 'correctness-build':
        request()
        test_configuration.run(REPOSITORY, args.output.resolve())
        harnesses = list((REPOSITORY / 'hyperraft-benchmark/build/install/hyperraft-benchmark/lib')
                         .glob('hyperraft-benchmark-*.jar'))
        if len(harnesses) != 1:
            raise ValueError('one installed common harness is required after the correctness build')
        window_evidence.preserve(REPOSITORY / 'hyperraft-benchmark/build/native-window-qualification',
            args.output.resolve() / 'native-window-qualification', source_snapshot(REPOSITORY),
            binaries(REPOSITORY, harnesses[0])[1], str(harnesses[0]))
    elif args.action == 'compatibility':
        qualify(roots(args.roots), args.output.resolve(), args.data_root.resolve())
    elif args.action == 'run':
        runtime_roots = roots(args.roots)
        require_timing_prerequisites(runtime_roots, args.output.resolve())
        execute(runtime_roots, args.output.resolve(), args.data_root.resolve(), EXPERIMENT,
                qualification=qualification(runtime_roots), reduce_results=False)
        validate(args.output.resolve(), args.report.resolve())
    elif args.action == 'validate':
        validate(args.output.resolve(), args.report.resolve())
    elif args.action == 'cold':
        require_steady_terminal(args.output.parent / 'measurement')
        single_run(args.output, args.data_root, args.report, atomic=True,
                   qualification=qualification(), reduce_results=False,
                   jvm_options=EXPERIMENT.jvm_options, observe_free=False, replication_window=2)
        validate_cold(args.output, args.report)
    elif args.action == 'codec':
        require_steady_terminal(args.output.parent / 'measurement')
        runtime_roots = roots(args.roots)
        execute({'r5': runtime_roots['r5']}, args.output.resolve(), args.data_root.resolve(),
                CODEC_EXPERIMENT, reduce_results=False)
        validate_codec(args.output, args.report)
    elif args.action == 'validate-codec':
        validate_codec(args.output, args.report)
    elif args.action == 'validate-all':
        print(validate_all(args.output, args.report))
    else:
        validate_cold(args.output, args.report)
