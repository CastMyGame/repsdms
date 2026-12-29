# Phase 3B.3F.10 · Internal DEV release hold

**No-go until separate owner authorization and a fresh successful operator preflight.** This sequence supersedes the deployment sequence in [the original release notes](official-curriculum-dev.md). Do not use cloudbuild.yaml for staging. It can promote immediately.

## Read-only observations, December 28, 2026

* Atlas RepsDevDB / repsdevdb, Free, replica-set connection, MongoDB 8.0.40 patch, 19 collections, 709 documents. Data 858,580 bytes, indexes 552,960 bytes, allocated 1,654,784 bytes. The other listed databases reported zero. The 342,307-byte package fits comfortably. Recheck usage at change time, serialize maintenance and avoid bulk rewrites. No managed backup assumption or tier change. The operator evidence command verifies snapshot transaction access on the target. This is still outstanding because local Google application-default authorization failed. The independent Atlas read connection worked.
* Catalog 29 rows. Exact agreement for 22/24. Only REP-025 at level 4 needs its spelling changed from Disruprtive Behavior to Disruptive Behavior. REP-026 and its proposed Inappropriate Language level 4 slot were free. No releases or selector. Keep every historical spelling and ID. 17 legacy assignments, 17 system templates including office and one active teacher template. One active Tardy L1 teacher binding, two inactive, no school override observed. Its teacher account and employee share a school. Defaults-only ignores overrides for new work and keeps previous pins.
* Across 271 discipline records, 50 nonarchived ordinary OPEN rows have neither pin nor snapshot. Levels 1 and 2 account for 41 and 9. Tardy 11, Device 6, Disruptive 11, Horseplay 9, Dress Code 9, Language 4. Device and Disruptive have one positive progress index each. For 49 cases there is one category/level system candidate. Language L2 has none. A candidate alone cannot prove original content. No duplicate open school/student/category group. 47 have exact student and employee school matches, two lack a matching student and one lacks a matching employee. Hold these three for identity review before any intervention.
* One additional OPEN Horseplay L1 has an ASSIGNED snapshot matching the system pin, category and level. One CLOSED Tardy L1 pin resolves to the teacher template. Leave both intact. Exclude 12 archived OPEN, 4 PENDING Failure to Complete Work, 62 CFRs (one obsolete reference), 24 behavioral concerns, 5 academic concerns and 85 shout outs. All 16 historical office referrals are level 4 without a requirement marker, 4 open and 12 closed. One lacks a matching student. Never create a retroactive reflection. Keep unknown identities inaccessible pending review.
* 121 account rows. Exact username/profile and school label matches using school or schoolName found for 84/88 teachers, 12/21 students, 1/3 administrators and 2/2 guidance accounts. Seven have no role array. These are relationship diagnostics, not proof of login or authorization. 35 students, 102 employees, 40/41 roster entries resolve to the same school, one orphan. Confirm current permissions and synthetic ownership individually. No hosted login or mutations performed.
* Five school maxima of four, one each zero, five and six. V1 uses four for all. No disciplineZone stored. UTC fallback can shift the optional offer date. Approve appropriate IANA zones before pilot use. Cycle boundaries and broader school acceptance remain 3B.4.
* Backend default served mvp-5488d2d-20261201-222421-0325b6a2 at 100%. Global Dev-Environment trigger disabled, no regional us-central1 trigger observed. Profile dev, managed notifications, Phase 1 routing and Gmail connection true, dispatch false. No explicit assignment switches observed. That binary predates the new protection. Frontend reps-dev deployment 8909121020 succeeded at 6ebb321. Recheck both after owner merges. No hosted end-to-end compatibility assertion.

## Notification reconciliation

Five CREATED intents on five cases, three ACCEPTED, one PENDING on an October 24 open case and one RECONNECT_REQUIRED on an October 21 CFR. No duplicate ID or duplicate per-case creation, FAILED or DISPATCHING state observed. No office/guidance arrays. Treat both unfulfilled notices as stale. Obsolete assignment metadata does not establish delivery outcome.

Do not reconnect or retry them. Preserve accepted receipts, provider metadata and historical snapshots. Keep the delivery hold and dispatch off across all serving versions. Before any future delivery authorization, inventory every state again including new test notices. Have an authorized operator compare provider evidence, incident currency and current recipients. Require a separate reviewed conditional reconciliation to quarantine obsolete IDs and uncertain outcomes without deleting evidence. Verify zero unreviewed eligible pending notices before lifting either gate. No automated reconciliation runs here.

## Controlled sequence after authorization

1. Confirm exclusive internal maintenance, blocked public intake and paused competing writes, approved staff, DEV-only payment and mail isolation, disabled triggers, approved source SHAs and a compatible recovery binary. Stop if any prior version can send mail during testing. Do not permit new guided cases until the compatible backend and frontend are confirmed. Use a clean detached deployment worktree on Windows with JDK 17, PowerShell 7 and existing DEV credentials. Do not change credentials in this procedure.

```powershell
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$project = 'repsdev31'
gcloud.cmd app services describe default --project=$project --format="yaml(split)"
gcloud.cmd builds triggers list --project=$project --format="table(name,disabled)"
gcloud.cmd builds triggers list --project=$project --region=us-central1 --format="table(name,disabled)"
gh api 'repos/CastMyGame/reps_ui/deployments?per_page=10' --jq '.[]|[.id,.environment,.sha]'
git rev-parse HEAD
if (git status --porcelain) { throw 'Use a clean reviewed checkout' }
$file = 'curriculum/reps-curriculum-1.0.0.json'
$jar = 'target/demo-gcloud-0.0.1-SNAPSHOT.jar'
if ((Get-FileHash $file).Hash -ne '8f2cd6d9cbc1fe7755ff5d7fabea5ca5c05b8e417e27400af783a323cbdfa7e9') { throw 'Package drift' }
mvn.cmd -B package
java '-Dloader.main=com.reps.demogcloud.services.CurriculumTool' -cp $jar org.springframework.boot.loader.launch.PropertiesLauncher validate $file
function Invoke-DevRelease {
    java '-Dloader.main=com.reps.demogcloud.services.DevCurriculumTool' -cp $jar org.springframework.boot.loader.launch.PropertiesLauncher @args
    if ($LASTEXITCODE) { throw 'Stop and inspect current state' }
}
Invoke-DevRelease preflight $file 0
$folder = Read-Host 'Existing restricted recovery directory outside checkout'
./scripts/Save-DevReleaseEvidence.ps1 -EvidenceDirectory $folder
```

2. Expect legacy revision zero and only the two catalog proposals. Stop on drift. The helper snapshots the three target collections in a read-only transaction, records absence, service traffic, flag allowlist and frontend IDs and checks Windows current-user DPAPI decryption. Retain its path and hash under access control. Never log the unencrypted evidence command. Restore-test encrypted contents in a disposable database as the same operator using Extended JSON. Verify typed IDs, counts and absence markers. No school, credential, communication or student mutation is authorized. Record approved synthetic case IDs separately during smoke testing.

3. In the disposable deployment checkout set the following under app.yaml env_variables, preserving unrelated settings. Review the file privately. Verify custom infraction mutations remain blocked by the API. Confirm GCP deployment target and branch before proceeding. Never deploy from the production project.

```yaml
  REPS_ASSIGNMENTS_GUIDED_ENABLED: "true"
  REPS_ASSIGNMENTS_REFLECTIONS_ENABLED: "true"
  REPS_ASSIGNMENTS_CUSTOM_AUTHORING_ENABLED: "false"
  REPS_EMAIL_DELIVERY_HOLD: "true"
  REPS_EMAIL_NOTIFICATIONS_DISPATCH_ENABLED: "false"
  REPS_EMAIL_GMAIL_CONNECTION_ENABLED: "false"
```

4. Stage without traffic. Verify the version URL, approved origin, sign-in contract, current traffic unchanged, effective profile and flags, disabled external transport and exact artifact. Check that deployment machinery will not alter unrelated resources. Stop if the runtime cannot enforce the hold.

```powershell
$version = 'curriculum-' + (git rev-parse --short HEAD)
gcloud.cmd app deploy pom.xml --project=$project --version=$version --no-promote
gcloud.cmd app versions describe $version --service=default --project=$project --format='value(versionUrl,servingStatus)'
gcloud.cmd app services describe default --project=$project --format='yaml(split)'
Invoke-DevRelease preflight $file 0
```

5. Only after fresh owner authorization for the two catalog writes and installation, execute each command separately and compare results. Confirm the exact matrix after correction and a single inactive release after installation. Record actual approval references.

```powershell
$approval = Read-Host 'Owner catalog and install approval reference'
Invoke-DevRelease catalog $file 0 CONFIRM-repsdev31 $approval
Invoke-DevRelease preflight $file 0
Invoke-DevRelease install $file 0 CONFIRM-repsdev31 $approval
Invoke-DevRelease preflight $file 0
```

6. With intake still paused, confirm the approved reps-dev frontend deployment SHA and successful checks. Promote only the compatible DEV API. Require separate activation approval, then verify selector revision 1 and the immutable digest.

```powershell
gcloud.cmd app services set-traffic default --splits="$version=1" --split-by=cookie --project=$project
$activation = Read-Host 'Owner activation reference'
Invoke-DevRelease activate $file 0 CONFIRM-repsdev31 $activation
Invoke-DevRelease preflight $file 1
```

7. Use approved synthetic accounts only. Verify an existing pin and its answers, explicit recovery preview without saving on other users, a new official default despite preserved override, automatic completion, repeat CFR and one notification intent, mandatory approval, independent subsequent office resolution and optional review. Verify no transport calls, rejection of unauthorized writes and no unexpected history changes. Review exceptions before reopening internal testing.

## Stop and rollback

Keep intake and mail held. Inspect selector, catalog and releases after any failure. Resume partial catalog work only after fresh validation and authorization. Leave an installed inactive package intact. For revision 1 only, after separate approval:

```powershell
$rollback = Read-Host 'Approved rollback reference'
Invoke-DevRelease rollback $file 1 CONFIRM-repsdev31 $rollback
Invoke-DevRelease preflight $file 2
```

Verify new selection returns to legacy and reopen existing guided and reflection pins. Legacy coverage is incomplete. Keep affected creation paused. Retain immutable releases and corrected IDs. Do not restore entire collections or delete pins. A catalog reversal needs separate approval and proof of no new references. Keep compatible binaries, both assignment flags and the UI in place. Never send new work back to the December 1 binary. Prefer a compatible forward fix. No reset mechanism or broad deployment is approved by this runbook.
