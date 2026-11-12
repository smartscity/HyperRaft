# Performance report contract: overview first, detail second

User-approved reporting preference, 2026-11-07. Apply to all subsequent HyperRaft
performance reports, including comparisons with JRaft. This governs presentation
and evidence; it grants no permission for new timed runs or production changes.

## 1. Overview — mandatory first section

- Identify report date, measured date, current HEAD, measured source, worktree
  changes and whether current production/build/harness match the measured inputs.
  A report refresh is not a new Benchmark. Mark drift or unavailable evidence.
- Show probe-free E2E Mean/P99/P99.9, workload, throughput when measured, matched
  competitor settings and baseline deltas. Separate default and optional settings.
- Show a side-by-side core-position table/diagram: admission/memory queues,
  network exchange including follower persistence, leader log durability, commit
  metadata durability, task queues, Apply, business CPU/state installation and
  result observation. Link every position to detailed step numbers.
- Label included work, unmeasured exclusive resource cost and N/A explicitly.
  Resource spans often overlap: never sum them into total latency or present a
  resource pie chart without an exhaustive exclusive decomposition.
- Separately show the same-request sequential path. For current normal writes:
  1→9→12→3→4→5; 2=9+12. Position 8 is within 9; 6/7 can overlap it.
  Only the request-wait portions of 10/11 belong to 12. With commit-observation
  schema 2, Apply may precede a post-publication durability marker, so full 11
  can extend past 12. Preserve full intervals, signed late-marker offsets and
  the exactly closing request partition separately. Never sum percentiles.
  Revalidate this mapping if probe boundaries change.
- JVM/GC/preemption is a possible cross-cutting influence. A P99 spike or aggregate
  GC counter is not request-aligned causal evidence.

## 2. Detail — all twelve normal-write positions

Each position must state:
1. Boundary, HyperRaft/JRaft Mean and tail, absolute/relative gap and equivalence limits.
2. Root-cause status: confirmed mechanism, partial evidence, hypothesis or UNKNOWN.
   Distinguish explaining a local path from proving a cross-engine difference.
3. Source/measurement references supporting the claim.
4. Candidate solution, necessary correctness invariant and falsifiable validation.
5. Tried options, experiment IDs, gains/regressions and scope of rejection.

Write the causal explanation as readable prose, not as a list of probe names or
compressed technical labels. Start with what the request is doing or waiting for,
which component must act next, and why that dependency exists. Then explain the
measured gap, what the experiment establishes, and what remains unresolved.
Define technical terms on first use; translate explanatory prose in the Chinese
report rather than leaving English shorthand. Use explicit controls for every
gain/regression and explain how a local gain can coexist with an E2E regression.
An optimization proposal must identify the wait it intends to remove and the
measurement that would support or reject that explanation. Apply this standard
to the overview, all twelve positions, experiment ledger and next-step plan.

For slower positions, explain how the competitor handles the same work using
the benchmark-pinned source version. Show side-by-side dependency diagrams where
they clarify batching, queue handoffs, disk/network overlap or completion.
Keep measurement endpoints visible, label untimed internals, and distinguish
source-confirmed mechanisms from unmeasured causal shares. Do not invent a
competitor advantage for a tied or faster HyperRaft position. Adapter differences
must not be described as universal engine behavior.

Do not manufacture a cause where evidence is absent. Missing independent JRaft
markers mean N/A, not zero. Untested proposals are NOT RUN, never ruled out.
A workload-specific regression does not permanently disprove an entire mechanism.

### Hierarchical timings and resource icons

Keep positions 1–12 and their boundaries stable when adding detail. Number child
intervals under their original parent, and provide deeper method/operation leaves
for expensive spans. Report measured self wall time, complete-call CPU time and
unobserved residue separately. Additive children must close to their parent's
duration; overlapping views and parallel branches must be explicitly marked.
An atomic leaf means the smallest observed operation, not a CPU instruction or a
claim that all internal waits have been identified. Use thread IDs, not names
alone, to correlate synchronous calls across replicas.

Place resource icons with readable labels on the overview and detailed diagrams:
network, disk, memory, thread handoff, computation, lock and JVM. Use mixed labels
where appropriate and UNKNOWN where exclusive attribution is unavailable. A
method touching disk is not entirely disk service time; wall-minus-CPU is not
automatically scheduling or GC. JVM overlaps are a separate evidence layer.
Keep a probe-free control beside deep diagnostics and disclose observer effects.

## 3. Experiment ledger and acceptance

Record source/control, workload/window/batch settings, repetition direction,
Mean/P99/P99.9, benefits and regressions, and retain/adopt/reject/unknown decision.
Keep prior runs immutable. Use within-run controls for attribution; never
subtract unrelated runner measurements as a causal effect. Explain next priorities.

## 4. Delivery

Deliver Chinese and English Markdown and localized diagrams, including Mermaid
source and renderable exports. Preserve old reports and raw evidence; use a dated
directory. Link source, run, manifest, validation and raw statistics. Render and
inspect diagrams, check local links and numerical consistency. State checks
actually executed versus inherited validation. Commit under repository rules;
publishing, pushing and new measurements retain their separate authorization rules.
