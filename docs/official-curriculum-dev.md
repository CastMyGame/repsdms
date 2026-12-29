# Official REPS curriculum 1.0.0 · proposed DEV change

**Historical reference.** Follow the [3B.3F.10 runbook](dev-release-readiness.md) for current gates, mail isolation and encrypted evidence. Its deployment order supersedes the steps below.

Owner educational acceptance is complete for all 24 assignments, including the final Inappropriate Language review in Phase 3B.3F.7. Deployment approval is outstanding. The four original REPS draft exports (Dress Code, Tardy/Device, Disruptive/Horseplay and Inappropriate Language) supplied the entries unchanged. All entries matched the accepted local preview after substituting the official IDs. Only the envelope and serialization changed.

[Package](../curriculum/reps-curriculum-1.0.0.json) · [checksum](../curriculum/reps-curriculum-1.0.0.json.sha256) · [schema and ID matrix](curriculum-installation.md)

SHA-256 over 342307 UTF-8 bytes with LF endings is `8f2cd6d9cbc1fe7755ff5d7fabea5ca5c05b8e417e27400af783a323cbdfa7e9`. Never edit this release after approval. Use a new version and separate review for corrections. Schema 1 contains six categories, 18 guided banks, six human-reviewed reflections, 90 objectives, 270 variants and 180 corrections.

## Read-only DEV findings · 2026-12-27

* RepsDevDB / repsdevdb, Atlas Free. 29 infraction documents. 22 of 24 slots already match by ID, exact name and level. Rename only REP-025 level "4" from Disruprtive Behavior to Disruptive Behavior. REP-026 was free and no competing Inappropriate Language level "4" was present. Insert only that new row. Preserve the three existing ObjectIds. Never rewrite prior referrals or descriptions. Old spelling searches can still be necessary.
* 17 legacy assignments. Of 18 templates, 16 are ordinary system templates, one is Office Referral and one is a teacher default. No guided bank version was present. Three teacher bindings, two inactive and one active Tardy L1. Converting the string target to ObjectId matched an active teacher template with the same creator and category. No active school binding observed. Reconfirm the teacher's current authorization and tenant ownership before any future override enablement.
* One open case with string pin and snapshot resolves to an older system template. One closed pin resolves to the teacher template. One CFR link did not resolve by string or ObjectId. CFR has no independent assignment. Investigate separately without relinking. 62 open and four pending rows had no pin or snapshot. No backfill. Five schools had maximum 4, two above 4 and one 0. Confirm pilot eligibility and handling of those nonstandard limits before enabling global selection.
* Neither release nor selector had rows. App Engine default traffic targeted mvp-5488d2d-20261201-222421-0325b6a2 (100%), predating this foundation. Profile dev, dispatch false, no explicit guided, reflection or custom authoring environment flags. Current source defaults all three to false. No assertion about other runtime property sources.
* Database data size 858580 bytes and index size 552960 bytes at audit. Check cluster-wide headroom again. [Atlas Free limits](https://www.mongodb.com/docs/atlas/reference/free-shared-limitations/) include 0.5 GB storage and 100 operations per second. Serialize maintenance, use the single package document and avoid bulk rewrites. Do not assume managed backups, upgrade the tier or add infrastructure.

## Operator plan after separate owner approval

1. Hold automatic deployment triggers before merging. The existing Cloud Build deploy step can promote traffic. Confirm the reviewed commit, compatible frontend, App Engine project repsdev31, service default, dev profile, existing Secret Manager numeric version 1 and approved operator access. No credential, network, role or plan changes. Stop if access or cluster capacity is insufficient. Check the existing tenancy, email and notification configuration. Never enable external dispatch.
2. Use an exclusive maintenance window with referral creation, catalog writes and competing releases paused. Record serving revision, selector, release inventory and exact catalog rows. Export Infractions, curriculum_selector and curriculum_releases where present through authorized encrypted storage. Record absent collections. Verify the export can be read. Keep private records and credentials out of the repository. Recheck binding/pin counts, nonstandard school limits and any external overrides. This selector applies to every school. No school-specific canary.
3. Build on JDK 17 from the backend root. Use the release-specific CLI below. It uses existing application-default Secret Manager authorization and the same strict SRV, database and TLS checks as DEV. Local fixture commands remain loopback only. The owner approval reference is an audit reference, not a credential or authentication mechanism. Keep the operator log. Run each stage separately and inspect the output. No Spring startup installer.

```powershell
mvn package
if ($LASTEXITCODE) { throw 'Build failed' }
$jar = 'target/demo-gcloud-0.0.1-SNAPSHOT.jar'
$file = 'curriculum/reps-curriculum-1.0.0.json'
if ((Get-FileHash $file).Hash -ne '8f2cd6d9cbc1fe7755ff5d7fabea5ca5c05b8e417e27400af783a323cbdfa7e9') { throw 'Digest mismatch' }
java '-Dloader.main=com.reps.demogcloud.services.CurriculumTool' -cp $jar org.springframework.boot.loader.launch.PropertiesLauncher validate $file
if ($LASTEXITCODE) { throw 'Validation failed' }
function Invoke-RepsDevRelease {
    java '-Dloader.main=com.reps.demogcloud.services.DevCurriculumTool' -cp $jar org.springframework.boot.loader.launch.PropertiesLauncher @args
    if ($LASTEXITCODE) { throw 'Stop and inspect release state' }
}
Invoke-RepsDevRelease preflight $file 0
```

4. Expect legacy revision 0, proposed rename and insert only. Reject any drift. In a separate deployment worktree, stage the approved app.yaml environment with REPS_ASSIGNMENTS_GUIDED_ENABLED=true, REPS_ASSIGNMENTS_REFLECTIONS_ENABLED=true, REPS_ASSIGNMENTS_CUSTOM_AUTHORING_ENABLED=false and REPS_EMAIL_NOTIFICATIONS_DISPATCH_ENABLED=false. Preserve other reviewed settings. Custom infraction writes remain blocked. Defaults-only mode bypasses saved overrides for new work but preserves bindings and earlier pins. Obtain explicit acknowledgement of this effect on the Tardy teacher. If continued custom selection is required, stop for a separate policy decision. Do not enable authoring to work around it.
5. Stage a compatible revision using `gcloud app deploy pom.xml --project=repsdev31 --version=curriculum-100 --no-promote`. Verify effective flags on the staged revision, confirm the deployed artifact and ensure no external delivery. Avoid mixed-version traffic. Keep intake paused.
6. Run the following individually after confirming the owner change reference. The catalog action conditionally updates one name and inserts one definition. It is resumable, not a transaction across both documents. Preflight checks the proposed matrix before edits and validates the actual matrix after edits. Installation repeats validation and does not select the package.

```powershell
$approval = Read-Host 'Approved DEV change reference'
Invoke-RepsDevRelease catalog $file 0 CONFIRM-repsdev31 $approval
Invoke-RepsDevRelease preflight $file 0
Invoke-RepsDevRelease install $file 0 CONFIRM-repsdev31 $approval
Invoke-RepsDevRelease preflight $file 0
```

7. Expect no catalog edits remaining and Already installed. Move traffic to the compatible revision with `gcloud app services set-traffic default --splits=curriculum-100=1 --project=repsdev31`. Confirm all traffic and flags before switching. Under the same hold, obtain final activation approval.

```powershell
Invoke-RepsDevRelease activate $file 0 CONFIRM-repsdev31 $approval
Invoke-RepsDevRelease preflight $file 1
```

8. Verify system revision 1, exact version and digest. With authorized DEV test accounts check a new default, an old unfinished snapshot, the retained override, guided scoring and office closure denied until reflection approval. Confirm no delivery. Reopen intake only after verification.

## Recovery

On timeout or conflicting state, keep the hold. Read selector and catalog first. Never blindly retry a stale revision. A partial catalog action can be rerun after preflight if the only difference is a completed intended edit. Repeat an identical install safely. A checksum conflict needs a new reviewed version. Before activation the selector stays legacy. Keep the inactive release.

After activation, with separately authorized rollback and confirmed revision 1, run:

```powershell
$rollback = Read-Host 'Approved rollback reference'
Invoke-RepsDevRelease rollback $file 1 CONFIRM-repsdev31 $rollback
Invoke-RepsDevRelease preflight $file 2
```

Verify legacy selection for future work and reopen a pinned 1.0.0 assignment on the compatible runtime. Preserve all packages, flags required by existing work and the corrected catalog. Legacy defaults have gaps, especially Level 4. Keep affected intake paused until coverage is verified. Never roll traffic back to the pre-foundation binary once new pins exist. Prefer a compatible forward fix. Catalog reversal requires separate approval, verified before-images and proof that no new references depend on either change. No automatic restore or record deletion.
