# Maven Central release operations

HyperRaft publishes under the user-supplied Central namespace and Maven group
`com.smartscity`. Namespace ownership must be verified by the maintainer in
[Central Portal](https://central.sonatype.com/publishing/namespaces) before the
first upload. This configuration does not establish namespace ownership.
Java packages remain `io.hyperraft.*`; no Raft API, wire or storage change is part
of this publishing work. The license is Apache-2.0, explicitly selected by the
maintainer on 2026-10-24. Developer metadata is the authenticated GitHub maintainer
`lyl2008dsg` (profile display name `smartscity`), not an invented developer list.

## Mandatory publication order

The maintainer required a successful real SNAPSHOT publication before any further
release upload on 2026-10-24. Apply this order to the first release and subsequent
versions. A local signing rehearsal or a green build does not satisfy the
SNAPSHOT gate.

| Stage | Required evidence before advancing |
| --- | --- |
| 1. Account and namespace | Correct Portal account can publish `com.smartscity`; SNAPSHOT publishing is enabled; Environment secrets and signing identity are configured |
| 2. Build and offline rehearsal | Maven and Gradle checks pass, required tests/gates pass, and all 15 artifacts, sources, Javadoc, signatures and dependency edges are verified without upload |
| 3. Publish `X.Y.Z-SNAPSHOT` | Actions uploads the complete publication set to the Sonatype SNAPSHOT repository and records the source commit, workflow run and resolved timestamped coordinates |
| 4. Consume that SNAPSHOT | A separate job/project with empty Maven/Gradle caches downloads the published artifacts, verifies their hashes/signatures and resolves internal dependencies; client, server and starter consumers compile and run a bounded smoke check |
| 5. Prepare `X.Y.Z` / `vX.Y.Z` | Qualification evidence is bound to the candidate source; all POMs agree, the final tag points at the tested commit, and the release build/test/bundle checks pass again |
| 6. Stage the release | Upload once with `autoPublish=false`; Sonatype reports `VALIDATED`; inspect all artifacts and test the staged release before approving Publish |
| 7. Publish and verify Central | Maintainer explicitly selects Publish; Portal reports `PUBLISHED` and a clean external consumer can resolve the complete release from Maven Central |
| 8. Announce | Publish GitHub Release notes for the exact tag and update README dependency examples only after stage 7 |

Any failure stops advancement. Build success, upload success, consumer acceptance,
Portal validation and public availability are distinct audit outcomes. Release
qualification does not imply Raft correctness proof or replace the repository's
broader acceptance requirements. Benchmark remains outside this publishing scope.

### SNAPSHOT qualification contract

Use `https://central.sonatype.com/repository/maven-snapshots/` for SNAPSHOTs.
Keep the regular release workflow restricted to exact `vX.Y.Z` / `X.Y.Z` pairs;
do not weaken its SNAPSHOT rejection to obtain a test upload. Use a separate
SNAPSHOT workflow/profile with a trusted mainline source commit, the same
15-artifact publication set and signing checks, and an Environment restricted to
that workflow's trusted refs. PR and fork jobs must never obtain those secrets.
Do not broaden the existing release Environment's tag rule for SNAPSHOT builds.
Credentials remain in Environment Secrets, never in the repository.

[Sonatype's SNAPSHOT documentation](https://central.sonatype.org/publish/publish-portal-snapshots/)
explains that SNAPSHOTs use a separate repository, can be overwritten, are
currently retained for 90 days, and do not receive the release Portal's component
validation. Consequently a successful SNAPSHOT cannot replace release staging or
Sonatype validation. SNAPSHOT publication makes test artifacts available to
consumers; `autoPublish=false` is not a manual approval boundary for this path.

The SNAPSHOT consumer must run after upload without reactor outputs, `mvn install`
results, Gradle composite builds, or a pre-populated local cache. Verify the parent
POM and all 14 library coordinates, including sources/Javadoc and signatures.
Resolve and retain each artifact's timestamp/build number and SHA-256 so a later
overwrite of the moving `-SNAPSHOT` alias cannot silently change the evidence.
Limit SNAPSHOT repository lookup to the HyperRaft group and disable release
resolution there. A download or dependency-resolution failure is a failed gate,
not an advisory warning.

Record the repository, source SHA, workflow identity, run ID/attempt, base version,
artifact manifest, signing fingerprint and consumer results. Bind evidence to the
release candidate's source, dependencies and publication configuration; an old
green run for another commit or an arbitrary uploaded JSON file is insufficient.
Only reviewed version/SCM and reproducible-build timestamp changes may differ
between qualification and release preparation. Source, dependency or publication
logic changes require new qualification except the explicit 0.1.0 engineering-only
exception below. The final release still runs its full
checks and staged-consumer validation because its bytes differ from a SNAPSHOT.

### Current rollout and the existing `v0.1.0`

The separate `snapshot.yml` pipeline implements validation, signed offline
staging, one upload and an independent consumer job. Formal staging is now an
explicit `workflow_dispatch` on an existing release tag, with a required
`snapshot_run_id`. Tag pushes cannot trigger formal staging. The workflow remains
disabled operationally until the approved candidate qualification and tag correction
are complete. Passing SNAPSHOT qualification never publishes a formal version.

`v0.1.0` initially points to `e450c4a59b1ae4375daa3606a320aca2ea2c48db`. The
explicit first-release exception below supersedes the previous instruction to
keep this unqualified tag immutable; it is not permission to move other tags. The first [staging run](https://github.com/smartscity/HyperRaft/actions/runs/40096501951)
passed validation and local signed-bundle checks but failed in the upload step.
Its audit reports `UNKNOWN_OUTCOME`, validation `UNKNOWN` and public publication
`NOT_REQUESTED`, without a deployment ID. These values do not establish that no
upload occurred. Inspect the deployment list under the actual token/namespace
owner before deciding whether any retry is safe.

A subsequent read-only query using the maintainer-provided session returned
`com.smartscity` / `VERIFIED`, initially `snapshotPublishing=false`, and zero deployments
for that namespace. This is a point-in-time reconciliation result, not evidence
of the original Maven error or proof that the configured token belongs to the
same account. The maintainer then authorized enabling SNAPSHOT publishing; the
namespace API confirmed `snapshotPublishing=true`. Never substitute the unrelated
GitHub-login namespace.

Qualify `0.1.0-SNAPSHOT` from the reviewed current `main` source plus this
publication change. Another session merged public API and runtime changes into
`main` during this rollout; those already-upstream changes are not reverted or
introduced anew by the publication PR. The independent consumer uses that current
public API. Record the actual source SHA and version/SCM substitutions.

The old `v0.1.0` predates those source changes. Qualification of the new SNAPSHOT
**does not qualify that old tag**, and rerunning the old workflow would still
lack the new gate. Its future formal execution path/version needs a separately
reviewed decision. The maintainer has now explicitly approved the bounded exception
below. Never silently claim the old tag contains newer fixes or publish merely to
test credentials.

The SNAPSHOT upload adapter retains only safe diagnostics such as
Maven exit code, a bounded failure category and HTTP status when available. Do not
retain raw credential-bearing logs or guess that `UNKNOWN_OUTCOME` means an
authentication failure. Reconcile release requests against Portal; reconcile SNAPSHOT requests against
the separate repository metadata and exact files before retrying. SNAPSHOTs do
not appear as ordinary release deployments.

### Approved first-release exception and formal staging boundary

The maintainer retained version `0.1.0` and then explicitly cancelled the extra
SNAPSHOT.2/local rehearsal cycle. Reuse successful SNAPSHOT.1 run
[`40104204959`](https://github.com/smartscity/HyperRaft/actions/runs/40104204959)
at `e9a1b9871f1f2998f67258b5ab0ec37d219bc981`. The release may differ only in
14 explicitly listed release-engineering/documentation files in
`qualification.py`; all Java sources, POMs, dependencies, build scripts, consumer
template and signing key must be identical. This is a one-version exception,
not a general exemption from qualification. The final release is built/tested
once in Actions and independently consumed from Sonatype before Publish.
After proving that bounded delta:

1. Preserve the original annotated tag object
   `fa7bc51597b4d0cc4aef7bbac2a582a58386c5dc` as
   `refs/tags/archive/v0.1.0-original` (its commit is
   `e450c4a59b1ae4375daa3606a320aca2ea2c48db`).
2. Reconcile Central coordinates, Portal deployments and GitHub Release assets.
   A Central 404 alone does not prove no pending deployment exists.
3. Correct `v0.1.0` once to the exact qualified candidate, using an expected-old-ref
   lease. Do not move any SNAPSHOT tag; freeze the corrected release tag permanently.
4. Enable and dispatch formal staging on `v0.1.0`, providing the successful
   SNAPSHOT run ID. Stop at `VALIDATED` plus staged-consumer PASS.
5. Obtain the maintainer's separate confirmation before formal Publish. This
   workflow implements no Publish request or GitHub Release announcement.

This approval covers the release engineering, commit/PR/mainline integration,
SNAPSHOT publication, one-time archived tag correction and formal staging. It does
not authorize new business changes, Benchmark measurement or public release.

Qualification is owned by `Qualification`: GitHub API provenance, workflow path,
successful validate/publish/consume jobs, authenticated source SHA and immutable SNAPSHOT
tag, run attempt, non-expired artifact ID, version, signing identity and complete
remote manifest must all agree. Download the report from that authenticated run;
an arbitrary local JSON is not qualification. Both validation and credentialed
staging repeat the gate. Exact source identity is the default; only the pinned
0.1.0 run/source and explicit file allowlist may use the exception above. The
source-equivalence audit records both commits and every changed path.

`PortalClient` owns bounded, single-origin authenticated requests. It uploads the
already verified ZIP exactly once with `publishingType=USER_MANAGED`, records the
returned deployment ID before polling, and accepts only `VALIDATED` with the exact
15-coordinate set. Upload timeouts retain `UNKNOWN_OUTCOME`; do not auto-retry an
upload. Read-only validation polling is bounded to 30 minutes. Redirects never
forward authorization, and raw service responses/logs are not exported.

`StagedRepository` selects the deployment-specific download endpoint, not the
account-wide latest-deployment endpoint. The staged consumer downloads and checks
every bundle file, verifies 57 signatures against the pinned public key, then
uses separate Maven/Gradle projects with empty caches to download directly from
that deployment and run the three embedded Aeron replica scenario. Consumer-cache
hashes must match the upload manifest. The final check requires the deployment
still be `VALIDATED` and all public release coordinates still absent.

Patterns: immutable identity/policy for qualification; Adapter for GitHub and
Sonatype; a shared Pipeline for independent consumers. Portal states remain a
bounded centralized polling policy, rather than separate classes for each state.
No Raft production class, public API, persistence format or protocol changes are
part of this release engineering.

All Central/GPG credentials remain in the `maven-central` Environment. The staged
consumer has no private signing key; its authenticated repository uses an
ephemeral environment header. Settings contain only an environment reference,
raw authenticated build logs stay in temporary private storage, and qualification
artifacts contain only public coordinates, hashes, source/run IDs and outcomes.

Acceptance before tag correction: Python failure-path checks, workflow lint,
source-delta verification and the existing successful SNAPSHOT.1 upload/consumer
evidence. Additional local full builds and SNAPSHOT.2 were cancelled by the maintainer. Acceptance before stopping for Publish confirmation: full
formal build/tests, exact bundle/signature checks, Sonatype `VALIDATED`, remote
staged-file verification and both independent consumers PASS. Record actual run
IDs, source SHA, deployment ID and final statuses after execution; these are not
claimed by the design itself.

### Running SNAPSHOT qualification

Use the existing `maven-central` Environment and its unchanged Tag rule
`v*.*.*`; no branch access or secret copies are needed. The SNAPSHOT workflow
accepts only `vX.Y.Z-SNAPSHOT.N`, where `N` is a positive attempt number. For
`0.1.0`, the first tag is `v0.1.0-SNAPSHOT.1`. Tags are immutable. The tag's
commit must be reachable from `origin/main`, match the event/checkout SHA, and
have the base version `0.1.0` in all POMs. A feature commit merged into main is
eligible; this does not require the tag to include unrelated later changes.

The prepare step changes all 17 POM versions to `0.1.0-SNAPSHOT` only in the
runner checkout and records its exact source SHA in the root SCM tag. It checks
that every tracked change is precisely this version/SCM substitution. The base
POMs in Git remain `0.1.0`; `v0.1.0` is never moved. The formal workflow excludes
SNAPSHOT tags in addition to its explicit pause.

1. Review and merge the publishing commit, with Maven/Gradle correctness checks
   and both disposable-key release/SNAPSHOT rehearsals passing.
2. Create the annotated `v0.1.0-SNAPSHOT.1` tag on the reviewed source and push
   that tag. This triggers **SNAPSHOT publication and consumer qualification**.
3. `validate` checks trusted source identity, metadata, tests and gates without
   the Environment. `publish` prepares the version, signs/stages all 15
   coordinates, verifies 57 payloads/signatures, and uploads once using only
   Environment Secrets. No test skips are permitted.
4. `consume`, with no Environment or publishing secrets, verifies all remote
   bytes and signatures and runs a separate project from an empty Maven cache
   and an empty Gradle user home. Both builds use the published JARs for three
   embedded Aeron servers, a client write of `42`, a linearizable read of `42`,
   replication to all three state machines, Spring configuration metadata and
   shutdown. This is a bounded one-JVM integration smoke check, not a multi-host
   acceptance result or Benchmark.
5. Retain the upload audit and `snapshot-qualification-<run>-<attempt>` artifact.
   The qualification JSON binds the source SHA, immutable tag, workflow run and
   attempt, signing fingerprint, 114 file hashes and timestamped remote paths.
   Missing files, changed remote metadata or a consumer failure stop acceptance.

For local offline testing, run `python3 -B scripts/release/rehearse.py --snapshot`.
It uses disposable version `0.0.0-SNAPSHOT`, a disposable signing key and locally
staged artifacts for the consumer. It never uploads, and its local consumer does
not satisfy the real remote qualification gate. CI runs both rehearsal profiles.

Consumers need the separate repository in addition to Maven Central:

```xml
<repository>
  <id>central-snapshots</id>
  <url>https://central.sonatype.com/repository/maven-snapshots/</url>
  <releases><enabled>false</enabled></releases>
  <snapshots><enabled>true</enabled></snapshots>
</repository>
```

Use `com.smartscity:hyperraft-client:0.1.0-SNAPSHOT`,
`com.smartscity:hyperraft-server:0.1.0-SNAPSHOT` or
`com.smartscity:hyperraft-spring-boot-starter:0.1.0-SNAPSHOT` as needed. This is a
moving test version. The retained qualification manifest identifies the exact
bytes tested; it must not be treated as an immutable production dependency.

## Publication plan and build ownership

The existing project is Gradle 8.14.5 / Java 21, not a pre-existing Maven project.
The Maven reactor builds the same source and tests. The root `pom.xml` owns the
version and JUnit BOM version; Gradle reads both. The explicit JUnit platform
also resolves launcher versions when Maven-local POMs lack Gradle module metadata.
Child parent versions must match exactly. Maven Wrapper
3.3.4 pins Maven 3.9.15 and its distribution SHA-256. Actions pins Temurin
21.0.12.1+1 (setup-java SemVer `21.0.12+101.0.LTS`); local builds require JDK 21.
Do not rename Java packages to match groupId.

| Published artifact | Purpose |
| --- | --- |
| `hyperraft-parent` | Shared POM metadata, dependency and plugin management; required by every child POM |
| `hyperraft-tools` | Shared bounded concurrency infrastructure |
| `hyperraft-core` | Domain contracts |
| `hyperraft-discovery` | Topology and registry contracts |
| `hyperraft-consensus` | Consensus behavior |
| `hyperraft-replication` | Replication coordination |
| `hyperraft-storage` | Log and snapshot storage |
| `hyperraft-transport` | Transport, RPC and codec contracts |
| `hyperraft-transport-aeron` | Aeron adapter |
| `hyperraft-observability` | Metrics and diagnostic adapters |
| `hyperraft-runtime` | Group execution and protocol runtime |
| `hyperraft-client` | Application client entry point |
| `hyperraft-server` | Embedded server entry point |
| `hyperraft-control-plane` | Governed operations library |
| `hyperraft-spring-boot-starter` | Spring Boot integration |

All use `com.smartscity:<artifact>:<version>`. Parent packaging is `pom`; the
other 14 artifacts are ordinary, unshaded JARs with sources and Javadoc. Their
transitive internal dependencies are all in this publication set. No separate
BOM is necessary for the initial unified version; the parent is published so
consumer POMs resolve. Users normally depend on client, server or the starter.

`hyperraft-control-app` and `hyperraft-integration-test` participate in the
reactor solely for compilation and acceptance. The Central plugin explicitly
excludes both. Benchmark, examples, MGT frontend, test JARs and SBE fixture JARs
are not published. Shared SBE fixtures compile only into test output; Maven
generates them from the same schema as Gradle, without creating a distributable
test classifier. Benchmark is never included or executed by these workflows.

`scripts/release/release_model.py` rejects drift in modules, versions and direct
dependencies. Maven `compile` represents both Gradle `api` and `implementation`;
Maven has no equivalent producer-side `implementation` visibility. Runtime-only
and test dependencies retain their scopes. The Micrometer BOM aligns Maven's
nearest dependency resolution with the existing Gradle selection. Keep changes
to dependency versions synchronized and run both builds. Module/API ownership
remains in [the package map](04-Module-Architecture/13-Package-Map.md).

When integrating the current domain/control baseline, retain Transport's direct
Jackson Databind dependency and Integration Test's test-only Control App edge.
These match Gradle: Admin observation/governance codecs need Jackson, and process-crash
acceptance launches the real Control App. They add no published artifact or
release permission. The separate Benchmark quick workflow verifies its opt-in
framework; timed measurement still requires separate authorization.

## Environment and repository controls

Configure [the repository environment](https://github.com/smartscity/HyperRaft/settings/environments)
named **`maven-central`** before making a release tag. Select **Selected branches
and tags**, add only a **Tag** rule `v*.*.*`, and allow no branches. The workflow
additionally requires exact `vX.Y.Z`, the event SHA, the peeled tag SHA and a
commit reachable from `origin/main`. Manual runs must also select a tag ref.
Restrict who may create/update release tags using the repository's rulesets.
Never move or recreate a release tag to point at different bytes, except for the
explicitly approved, archived first-release correction described above. After
that correction, `v0.1.0` is permanently immutable.

Enable required reviewers and prevent self-review where the GitHub plan permits
it. For private repositories, GitHub's plan can limit reviewer protection; do not
claim reviewer protection merely because an Environment exists. The current
repository was private when inspected, and its Environment UI offered tag
restrictions and secrets but no required-reviewer control. Do not change its
visibility to work around this. Sonatype manual Publish remains mandatory.

The release setup created this environment and saved its tag restriction; all
four Environment secret names were subsequently configured. The first staging
run imported the signing key and generated verified signatures. Check current
settings before use; these are setup/run records, not a claim that the Central
token has been accepted or that namespace access has been verified.

Normal CI runs on push/PR with `contents: read`, no Environment and no publishing
secrets. Its separate signed rehearsal generates a disposable test key and
version `0.0.0` in a temporary checkout, exercises the release profile with
upload disabled, verifies signatures, serves the bundle through an authenticated
loopback-only HTTP test repository, runs isolated Maven/Gradle consumers, and
deletes the test key/bundle. This local test uses a disposable fake header and
does not access Sonatype or satisfy the actual remote staging acceptance. No real
release key is imported into PR jobs. The release workflow has no PR or
`pull_request_target` trigger, uses SHA-pinned official Actions, keeps checkout
credentials out of Git config, and serializes staging without cancellation.
The upload jobs and authenticated staged-release consumer reference the protected
Environment. The staged consumer receives only the Central token, never the GPG
private key; the public SNAPSHOT consumer has no publishing credentials. Input refs enter
Python through environment variables, never interpolation into shell commands.

## Secrets and safe rotation

Create these **Environment Secrets**, not repository-wide PR credentials:

| Name | Value |
| --- | --- |
| `CENTRAL_USERNAME` | Central Portal user-token username |
| `CENTRAL_PASSWORD` | Central Portal user-token password |
| `GPG_PRIVATE_KEY` | ASCII-armored private signing key |
| `GPG_PASSPHRASE` | Nonempty signing-key passphrase |

Any token pasted into chat should be revoked and replaced before use. Do not
paste replacements into chat, source, issue/PR text, shell arguments or logs.
No real Central credential is necessary for local verification.

Prefer GitHub's **Add environment secret** UI. With an authenticated GitHub CLI,
the following commands prompt locally and do not put values in command history:

```sh
gh auth status
gh repo view smartscity/HyperRaft --json viewerPermission
gh secret set CENTRAL_USERNAME --repo smartscity/HyperRaft --env maven-central
gh secret set CENTRAL_PASSWORD --repo smartscity/HyperRaft --env maven-central
gh secret set GPG_PASSPHRASE --repo smartscity/HyperRaft --env maven-central
gpg --armor --export-secret-keys "$SIGNING_FINGERPRINT" |
  gh secret set GPG_PRIVATE_KEY --repo smartscity/HyperRaft --env maven-central
gh secret list --repo smartscity/HyperRaft --env maven-central
```

Do not use `--body VALUE`. `gh secret list` shows names, never values. If a token
must be rotated, revoke the old token in Portal, create a new one, replace both
Central secrets and validate account/namespace ownership. Rotate compromised
signing keys separately, publish the new public key, preserve revocation records
and retain old public keys for verification of previously released artifacts.

## GPG setup

Generate a dedicated release signing identity with GnuPG on a trusted machine:

```sh
gpg --full-generate-key
gpg --list-secret-keys --keyid-format LONG
gpg --armor --export "$SIGNING_FINGERPRINT" > hyperraft-signing-public.asc
gpg --keyserver hkps://keyserver.ubuntu.com --send-keys "$SIGNING_FINGERPRINT"
```

Choose an RSA signing key (3072 or 4096 bits), a real maintainer identity, a strong
passphrase and an expiry policy. Verify the fingerprint independently after
importing/exporting. Export only the intended signing key to the Environment;
the job rejects a keyring with multiple primary secret keys. Back up the key and
revocation certificate in secure storage. The public key must be retrievable by
Central before Portal validation can pass.

The publishing job imports from standard input into a `0700` temporary keyring.
The passphrase reaches Maven GPG Plugin 3.2.8 via `MAVEN_GPG_PASSPHRASE` with
`bestPractices=true`; it is never placed in a command argument or settings file.
The final cleanup kills that keyring's agent and deletes it. Force-cancelled
jobs rely on disposal of the GitHub-hosted runner as the final cleanup boundary.
Do not use a persistent self-hosted runner without an equivalent cleanup policy.

## Local preflight (no upload)

Use JDK 21 and a complete checkout. The normal command compiles and runs the
existing unit and real Aeron integration tests, without credentials:

```sh
python3 -B -m unittest discover -s scripts/release -p 'test_*.py' -v
python3 -B scripts/release/preflight.py metadata
./mvnw -B -ntp clean verify
python3 -B scripts/release/preflight.py tests
./gradlew clean build -PincludeBenchmark=false --no-daemon --console=plain
```

Tests fail the release gate on failures, errors, skipped tests, missing module
reports or missing mapped architecture/correctness evidence. Maven XML is
adapted into the existing gate parser; the inventory and assertions are not
weakened. Full browser/MGT acceptance remains a separate existing acceptance
procedure; this publishing task does not relabel the Java tests as that proof.

For a real release candidate, update the root and all child parent versions in a
reviewed commit with the pinned versions plugin, then verify the resulting diff:

```sh
./mvnw -B -ntp versions:set -DnewVersion=X.Y.Z -DgenerateBackupPoms=false
python3 -B scripts/release/preflight.py metadata
```

Replace `X.Y.Z` with the intended version. Do not infer a first release number
from the architecture's `v1.0` label. The maintainer selected `0.1.0` for the
initial publication candidate, with exact tag `v0.1.0`. The root POM owns the version; every child parent version
must match, and Gradle reads the root POM. Maven SCM metadata also derives its
tag from that version as `v${project.version}`. Preflight rejects mismatched tags,
independent module versions and SNAPSHOT releases before accessing credentials.
Preparing this version does not mean it is publicly available on Central.

With a release version and an isolated signing keyring, read the passphrase
securely (Bash syntax below), then generate and inspect the entire signed bundle:

```bash
read -r -s -p 'Signing passphrase: ' MAVEN_GPG_PASSPHRASE
export MAVEN_GPG_PASSPHRASE
./mvnw -B -ntp -Prelease -Dcentral.skipUpload=true clean deploy
python3 -B scripts/release/preflight.py tests
python3 -B scripts/release/preflight.py bundle --verify-signatures \
  --bundle target/central-publishing/central-bundle.zip
unset MAVEN_GPG_PASSPHRASE
```

Use a disposable checkout/version and disposable key for a configuration-only
rehearsal. Do not upload its key to public servers or use its artifacts for a
real release. After committing the files, `python3 -B scripts/release/rehearse.py`
automates this on any machine with GnuPG; it copies tracked files, chooses test
version `0.0.0`, runs all tests and preserves only summary evidence. The same
command runs on Linux in PR CI. The release profile defaults to `central.skipUpload=true` even
when `deploy` is requested. Normal `mvn verify` has no remote publication binding;
normal `mvn deploy` is also disabled. Never add `-X`, `--debug`, `help:effective-settings`,
`-DskipTests`, `-Dmaven.test.skip=true` or test-failure-ignore options to release
jobs. Never turn `autoPublish` on without a separately reviewed policy change.

## Tag and Actions procedure

1. Complete real, source-bound SNAPSHOT upload and independent consumer acceptance
   for the exact candidate SHA, or the explicit 0.1.0 engineering-only exception.
   Review the source identity and retained acceptance results.
2. Keep all POM versions and Gradle's shared version synchronized. Any source,
   dependency or publication-logic change outside the explicit exception invalidates
   the old qualification.
3. Create the exact annotated `vX.Y.Z` tag only under maintainer authorization.
   For the initial `0.1.0`, follow the approved archive/correction exception above.
   Do not publish a GitHub Release as an upload trigger.
4. Enable the workflow after qualification and explicitly dispatch the release
   tag, supplying the successful SNAPSHOT run ID:
   `gh workflow run release.yml --repo smartscity/HyperRaft --ref vX.Y.Z -f snapshot_run_id=RUN_ID`.
   The workflow must exist on the default branch. Branch dispatches fail before
   secrets; tag pushes do not stage. The run ID is validated as an integer.
5. Validation authenticates the SNAPSHOT workflow/run/artifact provenance and
   candidate source equivalence, then checks every intended coordinate on Central.
   Only HTTP 404 means absent; timeout, denied or rate-limited requests abort.
   The stage job repeats eligibility; no duplicate full build runs in validation.
6. The pinned Maven plugin runs the full build/tests once and signs the complete
   bundle locally with upload disabled and no Central credentials. After `clean`, eligibility evidence is reverified and copied
   into the new audit directory. Every artifact/checksum/signature is checked.
7. The Portal adapter uploads that exact ZIP once as `USER_MANAGED`, records its
   returned deployment UUID, and waits for `VALIDATED`. There is no upload-time
   rebuild or re-signing, and no Publish API call. Unknown outcomes are not retried.
8. A separate authenticated consumer job downloads from that one deployment,
   checks all remote files/signatures, and independently builds/runs Maven and
   Gradle consumers with empty caches. Both consumer caches must match the
   uploaded manifest. Recheck `VALIDATED` and public coordinate absence, retain
   `staged-qualification-<run>-<attempt>`, and stop for maintainer confirmation.

Audit records contain commit, tag, version, SNAPSHOT run/attempt, artifact names,
bundle/file hashes, test/gate results, Portal deployment UUID and explicit
unpublished status. Temporary signing material and raw authenticated consumer
logs are never artifacts. Portal requests keep credentials only in memory and
never follow authenticated redirects. A missing upload response means
`UNKNOWN_OUTCOME`: reconcile the unique deployment name in Portal before retrying.

## Portal validation, manual Publish and public release

| State | Meaning |
| --- | --- |
| Workflow validation passed | Version/identity/build/test preflight passed |
| Upload success | Central accepted the bundle |
| `VALIDATED` | Portal validation passed; artifacts remain staged |
| `PUBLISHED` | Maintainer published in Portal and artifacts became public |
| `UNKNOWN_OUTCOME` | Failed request/run may already have uploaded; inspect Portal |

Open [Portal deployments](https://central.sonatype.com/publishing/deployments),
match the deployment name/UUID and audit, review all 15 artifacts, signatures,
license, dependency closure and validation errors. Only after those checks use
the Portal's **Publish** action. This is a deliberate maintainer action.

Wait for the deployment's `PUBLISHED` state and confirm all intended POMs/JARs
resolve from Maven Central. Only then publish GitHub release notes and update
the README's pending-version statement. The workflow intentionally has no
`contents: write`, cannot create a public GitHub Release, and cannot mistake an
uploaded bundle for a public release. GitHub's green Environment deployment
status here means **Central staging**, not public Maven availability.

## Failures and retries

| Symptom | Action |
| --- | --- |
| Tag/POM mismatch or SNAPSHOT | Fix version in a reviewed commit; do not move a released tag |
| Existing coordinate | Stop; Central release versions are immutable; use a new version |
| 401/403 upload | Check the rotated Portal user token and verified namespace |
| No signing key / bad passphrase | Check Environment secret names, armor, expiry and fingerprint |
| Signature not verifiable in Portal | Publish the correct public key and check keyserver propagation |
| Missing source/Javadoc/POM | Run offline bundle verification; inspect artifact whitelist |
| Test skip/failure or missing gate | Resolve the failure; never override the test gate |
| Job blocked by Environment | Dispatch a release tag and check the saved Tag rule and reviewers |
| Validation timeout/network loss | Inspect Portal by name/UUID before any retry |
| Workflow success but no Central version | Expected until manual Publish and repository propagation |

Do not automatically retry upload calls. A failed/cancelled workflow can leave a
pending deployment. If nothing is public, inspect/drop failed or duplicate
unpublished Portal deployments before explicitly retrying the same immutable
tag. A partial public release requires a new unified version, not republishing
only missing modules. Central preflight and Portal validation
reject any already-published coordinate, and concurrency prevents overlapping
uploads from this workflow. Pending deployment cleanup remains a maintainer
responsibility; public availability and successful upload are separate facts.

## Design and review boundary

Parent POM owns common build/publication policy; child POMs own direct
dependencies. `ReleaseProject` owns immutable coordinates and parity rules;
`SnapshotIdentity` owns the strict tag/version/source relationship and runner-only
POM preparation. Snapshot artifact policy owns exact files and signer identity;
the consumer adapter owns bounded public downloads, remote metadata stability
and empty-cache process lifecycles. Preflight owns read-only eligibility and
artifact checks; the formal Portal adapter owns bounded authenticated requests
and the release upload pipeline owns single-upload audit outcomes. The SNAPSHOT
upload adapter owns its temporary Maven log/settings lifecycle. Actions composes
the ordered pipeline. This uses Pipeline, Policy/Value Object and Adapter
boundaries without adding Java core state, threads, protocols or abstractions.
State/Strategy/Factory/Builder, Abstract Factory, Facade, Command, Chain of
Responsibility, Decorator, Composite and Observer add no useful runtime variation
here; validation rules use a single policy rather than a Specification object
graph. The shared offline rehearsal uses a two-profile pipeline rather than an
inheritance-based Template Method. The consumer reuses the public Client Builder
and Server factory; its temporary counter owns only the replicated value.
No existing Java core class gains fields, responsibilities, threads or branches.
The existing Control bytecode boundary test locates the compiled production
classes through their code source instead of a Gradle-only path; all original
assertions remain intact. Architecture and pattern review must confirm no
production Java source changes in this PR.

References: [Central Maven plugin](https://central.sonatype.org/publish/publish-portal-maven/),
[Maven GPG guidance](https://maven.apache.org/plugins/maven-gpg-plugin/usage.html),
[GitHub Environment availability](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments).

### 0.1.0 staging reconciliation

Formal tag `v0.1.0` was corrected once to
`3a72355442eb4840d26264b0d7e8bcce4a067756`; the archived tag retains its original
annotated object. Formal run
[40111938808](https://github.com/smartscity/HyperRaft/actions/runs/40111938808)
built successfully: 606 tests, including 185 integration tests, zero failures,
errors or skips; 57 signatures checked. Its single upload created deployment
`31ff129d-13a2-4970-a4a1-4765896ed93f`, confirmed `VALIDATED` through Portal.
The run stopped because the parent POM's `?type=pom` purl qualifier was compared
as a different coordinate. Only that exact parent packaging qualifier is now
normalized; other qualifiers and coordinate changes remain failures.

`verify-staged.yml` resumes read-only acceptance of this existing deployment.
The immutable `v0.1.0-verify.N` tags identify verification tooling only, do not
publish versions, and use the existing Environment tag rule without expanding
secret access. The formal tag and artifacts remain at `3a72355`. The recovery
pins the original source/run/artifact/deployment/bundle hash, checks that only
verification tooling changed, and downloads/verifies/consumes the same staged
bytes. It has no build, signing, upload or Publish step. Independent consumer
acceptance passed in the final verification run recorded below.

The first read-only verification downloaded all staged files and verified their
signatures, then failed in Maven consumption. Inspection found the reused sample
still required a SNAPSHOT JAR filename. Staging configuration now substitutes only
that identity assertion with the exact requested release JAR suffix; the three
replica scenario is unchanged. Verification emits a bounded, credential-redacted
failure excerpt; raw authenticated logs are still destroyed, never archived.


### 0.1.0 ready for Publish confirmation

[Verification run 40113795561](https://github.com/smartscity/HyperRaft/actions/runs/40113795561)
completed successfully on 2026-10-24 at 16:58 UTC, using verification tooling
`d0f5093ba5fb53cf1280f0bfeb98afd25e1cc7f1` (`v0.1.0-verify.2`). This tooling identity
is separate from the release source `3a72355442eb4840d26264b0d7e8bcce4a067756`
(`v0.1.0`, artifact version `0.1.0`). The release tag was not moved again.

- Deployment: `31ff129d-13a2-4970-a4a1-4765896ed93f`, still `VALIDATED`.
- Original formal build: 606 tests, 185 integration tests, zero failures/errors/skips;
  153 gates PASS, zero missing tests. Release scripts: 46 tests PASS; actionlint PASS.
- Remote acceptance: 342 file hashes and 57 signatures verified against the original
  uploaded bundle; all 15 coordinates present.
- Independent Maven and Gradle consumers: empty caches; each started three embedded
  Aeron replicas, wrote/read 42, checked all replicas applied, and shut down cleanly.
- [Qualification artifact](https://github.com/smartscity/HyperRaft/actions/runs/40113795561/artifacts/12567428564):
  SHA-256 `7715dec63ce35829704499c3a9da07116ce2ec95ddfd71338590ee0436af344a`.
- Original bundle SHA-256:
  `71e6695e2cfcee5aad2f89add48fcfd0d0f9636b0b72fb8cebd813594088d2f1`.
- Public coordinates remained absent at the final check. Publish and GitHub Release
  announcement were NOT REQUESTED. Benchmark NOT RUN. Credentials remain solely in
  the existing Environment Secrets.

Stop here for the maintainer's explicit Publish confirmation. Publish the existing
validated deployment; do not rebuild, reupload, rerun the original staging job or
move the formal tag. Recovery changed only verification tooling and documentation,
not the signed release artifacts.
