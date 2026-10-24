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
logic changes require new qualification. The final release still runs its full
checks and staged-consumer validation because its bytes differ from a SNAPSHOT.

### Current rollout and the existing `v0.1.0`

This section defines the required sequence; SNAPSHOT upload, consumer acceptance
and automatic enforcement of their prerequisite are **not yet implemented** in
the current release workflow. Until that work is verified, maintainers must not
create another release tag or dispatch/retry the release upload. Do not describe
this document change as a working automated gate.

`v0.1.0` already points to `e450c4a59b1ae4375daa3606a320aca2ea2c48db`. Keep it
immutable. The first [staging run](https://github.com/smartscity/HyperRaft/actions/runs/40096501951)
passed validation and local signed-bundle checks but failed in the upload step.
Its audit reports `UNKNOWN_OUTCOME`, validation `UNKNOWN` and public publication
`NOT_REQUESTED`, without a deployment ID. These values do not establish that no
upload occurred. Inspect the deployment list under the actual token/namespace
owner before deciding whether any retry is safe.

A subsequent read-only query using the maintainer-provided session returned
`com.smartscity` / `VERIFIED`, `snapshotPublishing=false`, and zero deployments
for that namespace. This is a point-in-time reconciliation result, not evidence
of the original Maven error or proof that the configured token belongs to the
same account. Enable SNAPSHOT publishing under this account before its first
SNAPSHOT upload; never substitute the unrelated GitHub-login namespace.

First qualify `0.1.0-SNAPSHOT` from that exact source baseline, with the version
and SCM substitutions explicitly recorded. Do not substitute the independent
local development branch. A separate successful SNAPSHOT can qualify the existing
tag's source, but a new workflow commit does not change the workflow stored in
that old tag: rerunning the old job would still lack the new automatic gate.
Resume this candidate only through a reviewed execution path that consumes the
qualification evidence while preserving the tag, or explicitly choose a new
version if release-source changes are necessary. Never move `v0.1.0`, silently
claim it contains newer fixes, or publish it merely to test credentials.

Before implementation is complete, also retain safe upload diagnostics such as
Maven exit code, a bounded failure category and HTTP status when available. Do not
retain raw credential-bearing logs or guess that `UNKNOWN_OUTCOME` means an
authentication failure. A failed request must still trigger Portal reconciliation
before retrying.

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

## Environment and repository controls

Configure [the repository environment](https://github.com/smartscity/HyperRaft/settings/environments)
named **`maven-central`** before making a release tag. Select **Selected branches
and tags**, add only a **Tag** rule `v*.*.*`, and allow no branches. The workflow
additionally requires exact `vX.Y.Z`, the event SHA, the peeled tag SHA and a
commit reachable from `origin/main`. Manual runs must also select a tag ref.
Restrict who may create/update release tags using the repository's rulesets.
Never move or recreate a release tag to point at different bytes.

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
upload disabled, verifies signatures and deletes the test key/bundle. No real
release key is imported into PR jobs. The release workflow has no PR or
`pull_request_target` trigger, uses SHA-pinned official Actions, keeps checkout
credentials out of Git config, and serializes staging without cancellation.
Only the staging job references the protected Environment. Input refs enter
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

1. Complete stages 1 through 4 of the mandatory publication order. Require a
   real, source-bound SNAPSHOT upload and clean consumer acceptance before
   beginning this procedure; the local signed rehearsal alone is insufficient.
2. In a reviewed follow-up commit, choose the release version and update all
   POMs. Verify qualification still applies to the source/configuration, run the
   commands above and inspect the 15-artifact publication plan.
3. After explicit release authorization, create and push the annotated tag
   `vX.Y.Z` for that exact mainline commit. Tag creation/push is intentionally not
   included in the setup commands. Do not create a publicly released GitHub
   Release as an upload trigger; keep release notes in draft until Central is public.
4. A tag push triggers `.github/workflows/release.yml`. Alternatively dispatch
   an existing tag with `gh workflow run release.yml --repo smartscity/HyperRaft
   --ref vX.Y.Z`. The workflow must already exist on the default branch for
   manual dispatch. Branch dispatches fail before reaching secrets.
5. Validation checks every intended POM coordinate on Maven Central. Only HTTP
   404 means absent; timeout, denied or rate-limited requests abort. Build/test
   runs without secrets. The staging job rechecks identity and availability.
6. Staging generates Sources/Javadoc, signs, creates an offline bundle and
   validates every artifact/checksum/signature before upload. The pinned
   `central-publishing-maven-plugin:0.12.0` then builds and uploads one reactor
   bundle, with `autoPublish=false`, `ignorePublishedComponents=false` and
   `waitUntil=validated`. It never releases individual modules independently.
7. The audit compares every rebuilt POM/JAR payload hash with preflight, verifies
   every signature again, and records the final bundle hash. OpenPGP signature
   creation timestamps may change on re-signing. If original payload bytes
   differ, inspect/drop that Portal deployment; do not Publish.

The upload step's temporary settings file contains only environment references
for server ID `central`. Raw Maven output from the credential-bearing step is
kept in a private temporary file and deleted; only explicit audit fields are
retained. Key files, raw upload logs and settings are never CI artifacts. Audit
records include commit, tag, version, artifacts, bundle SHA-256, test/gate results,
Portal link and any deployment UUID emitted by the plugin. If no UUID can be
extracted, locate `HyperRaft-X.Y.Z` in the Portal; do not fabricate an ID.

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
only missing modules. Central checks plus `ignorePublishedComponents=false`
reject any already-published coordinate, and concurrency prevents overlapping
uploads from this workflow. Pending deployment cleanup remains a maintainer
responsibility; public availability and successful upload are separate facts.

## Design and review boundary

Parent POM owns common build/publication policy; child POMs own direct
dependencies. `ReleaseProject` owns immutable coordinates and parity rules;
preflight owns read-only eligibility and artifact checks; the upload adapter
owns its temporary log/settings lifecycle and audit outcomes. Actions composes
the ordered pipeline. This uses Pipeline, Policy/Value Object and Adapter
boundaries without adding Java core state, threads, protocols or abstractions.
State/Strategy/Factory/Builder, Abstract Factory, Facade, Command, Chain of
Responsibility, Decorator, Composite and Observer add no useful runtime variation
here; validation rules are kept together rather than made into an object graph.
The existing Control bytecode boundary test locates the compiled production
classes through their code source instead of a Gradle-only path; all original
assertions remain intact. Architecture and pattern review must confirm no
production Java source changes in this PR.

References: [Central Maven plugin](https://central.sonatype.org/publish/publish-portal-maven/),
[Maven GPG guidance](https://maven.apache.org/plugins/maven-gpg-plugin/usage.html),
[GitHub Environment availability](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments).
