# Git Commit Message Convention

This convention is mandatory for every Git commit message drafted or created
for this repository, across sessions and agents. Apply it without waiting for
the user to request the format again. Here, “comment” means the Git commit
message; source-code comments continue to follow the Javadoc conventions.

## Completion and commit ownership

Under the repository's AGENTS.md completion rule, an authorized implementation
or documentation task ends with a local Git commit after applicable verification
passes, unless the user explicitly requests otherwise. Stage the task's modified
and new files, preserve unrelated work and report the resulting commit and
worktree state. Read-only reviews and message-draft-only requests do not authorize
new implementation or commits. Failed or unfinished work must be reported rather
than committed as completed. A local commit does not authorize a push, tag or release.

## Required structure

1. Use an English Conventional Commit subject describing the final change.
2. Add concrete English bullets covering behavior, ownership, lifecycle,
   architecture, and relevant verification changes.
3. Add aligned capability and review status lines for the applicable work.
4. Report applicable gate results, including `ACTIVE_GATE`,
   `ARCHITECTURE_GATE`, and `MISSING_TEST` when evaluated.
5. Report the final clean-build command/result, total tests, integration tests,
   failed tests, and skipped tests when available.
6. End with an explicit `Benchmark` status.

Use this layout, replacing placeholders with actual evidence:

```text
<type>(<scope>): <summary>

- <concrete behavior or responsibility change>
- <concrete lifecycle, safety, or architecture change>
- <regression coverage or documentation change>

<Capability / Review>              <status>
Design Pattern / Coding Rules     <status>

ACTIVE_GATE        <passed> / <total> <result>
ARCHITECTURE_GATE  <passed> / <total> <result>
MISSING_TEST       <count>

Final clean build
<command and result>
<total> tests
<integration> integration tests
<failed> failed
<skipped> skipped                  <status>

Benchmark                         <status>
```

## Evidence rules

- Use `✅` only for verified completion or passing checks. Report failures
  explicitly; use `NOT RUN` for unexecuted checks and `N/A` for inapplicable
  items. Documentation-only work does not imply that a build was run.
- Test counts and gate totals must come from actual results for the relevant
  code snapshot. If citing a prior run, identify it; do not present it as a new
  run. Never reuse numbers from an example or an unrelated revision.
- Include breaking API, persistence, or wire changes explicitly. Use the
  Conventional Commit `!` marker and a `BREAKING CHANGE:` paragraph when
  applicable.
- Benchmark remains `NOT RUN` unless execution was explicitly authorized and
  actually completed. This format never grants permission to run Benchmark.
- Git generates commit hashes, authors, dates, and tags; do not invent these
  as part of a message draft.
- This convention defines message format. A request to draft a message does
  not itself authorize committing, tagging, or pushing.
