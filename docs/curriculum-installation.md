# Installing a REPS system curriculum locally

The [JSON Schema](curriculum.schema.json) describes schema 1. The [complete fixture](../src/test/resources/curriculum-fixture.json) contains synthetic matching exercises for all 24 slots. These test the engine. They have no educational approval.

## Catalog review before release

| Exact name | L1 | L2 | L3 | L4 |
|---|---|---|---|---|
| Tardy | REP-001 | REP-002 | REP-003 | REP-022 |
| Unauthorized Device/Cell Phone | REP-013 | REP-014 | REP-015 | REP-024 |
| Disruptive Behavior | REP-007 | REP-008 | REP-009 | REP-025 (rename proposed) |
| Horseplay | REP-004 | REP-005 | REP-006 | REP-023 |
| Dress Code | REP-010 | REP-012 | REP-011 | REP-021 |
| Inappropriate Language | 679b911f7e1f8d36f21a8117 | 67bcc6f87ec7ca8e57645da1 | 67bcc7027ec7ca8e57645da2 | REP-026 (proposed) |

Based on the Phase 3B.3F.1 inventory. No fresh hosted lookup. The three hex IDs represent ObjectIds. Levels in Infractions are strings. The package uses integer levels and textual IDs. Never derive levels from ID order.

* For REP-025 require exactly one level "4" record named "Disruprtive Behavior", no competing corrected key and the original ID. Change only its infractionName to "Disruptive Behavior" after approval. Leave past case names, student work, snapshots, references and bindings untouched. Historical queries by the new name alone will not include the old spelling.
* Reserve REP-026 only after checking for ID and normalized key conflicts. Proposed document is `{"_id":"REP-026","infractionName":"Inappropriate Language","infractionLevel":"4"}`.
* The installer never edits Infractions. CurriculumPackageTest simulates both repairs. Real corrections need separate approval and a reviewed catalog operation. V1 uses four levels even when historical school settings differ. Preserve the stored values.

## Data contract and selection

All fields are required, including the explicit null on the unused branch. Unknown fields, duplicate JSON keys and trailing data are rejected. Use UTF-8 without BOM, at most 4,000,000 bytes. A version identifies the exact bytes, including whitespace. Keep reviewed files unchanged.

* Exactly one entry per listed name and level, with a distinct catalogId. Validate against the destination catalog before installation and activation. IDs are unique ignoring case. Normalized name collisions are rejected. Each compiled snapshot must pass the existing assignment size check.
* Each guided entry has five distinct objective titles. Each objective has three distinct primary prompts and at least two distinct corrective prompts. All corrections within an objective are compatible with all its variants. Each correct index is zero-based into four distinct choices. The compiler generates stable objective, primary, corrective and answer IDs from array order. The guided v2 engine shuffles choices, scores only first primary answers, requires four of five, and times the explanation for 60 seconds after a second miss. Success closes the case. Reviewers must verify educational equivalence and correctness before approval.
* Level 4 compiles to one required written prompt with a 3,000-character limit. Cover the pattern, contributing circumstances, solutions and support. No automatic grading. The originating teacher or a same-school administrator must approve before administrator remediation and closure. See [lifecycle](assignment-lifecycle.md).
* Only use with guided and reflection capabilities enabled. This local tool cannot enable application settings. It has no web endpoint, scheduled job or startup seed. No per-school copies are needed. Teacher binding, school binding and school default retain precedence when authorized for levels 1–3. Level 4 bypasses overrides. Special communications, incomplete work, direct referrals and custom names stay outside the release matrix.
* Each approved insert stores the reviewed payload, SHA-256, approval reference and timestamp in curriculum_releases keyed by version. Derived template IDs are `reps:curriculum:<version>:<catalogId>`. Legacy assignment_templates stay unchanged. Keep all releases available. The resolver checks the selector for each new default, caching up to four immutable decoded releases. Pinned IDs resolve their own version even after rollback. The ordinary template authoring list remains separate.
* A single curriculum_selector document records the revision, current version and activation history. Activation uses the observed revision as a compare-and-set fence. Two first activations cannot both insert the same selector. Stale writes and content conflicts must be investigated before retrying. Rollback selects an earlier installed version or legacy for future work. Previously assigned snapshots remain intact.

## Local operator commands

Run in PowerShell from repsdms with JDK 17 and a packaged backend. The tool accepts only a loopback rs0 fixture on port 27019 and a phase3b3 database name. The fixture requires the synthetic catalog IDs in the example. The installer refuses incomplete catalogs. The opt-in replica test builds its own complete catalog in a random test database and removes only that test database.

```powershell
mvn "-Dtest=CurriculumPackageTest,CurriculumStoreTest" "-Dreps.test.curriculumReplica=true" package
$jar = 'target/demo-gcloud-0.0.1-SNAPSHOT.jar'
$file = 'src/test/resources/curriculum-fixture.json'
function Invoke-RepsCurriculum {
    java '-Dloader.main=com.reps.demogcloud.services.CurriculumTool' -cp $jar org.springframework.boot.loader.launch.PropertiesLauncher @args
    if ($LASTEXITCODE) { throw 'Curriculum command failed' }
}
$db = docker --context desktop-linux exec reps-phase3b3-rs mongosh --quiet --eval 'print(db.adminCommand({listDatabases:1,nameOnly:true}).databases.map(x=>x.name).filter(x=>/^reps_phase3b3_[a-f0-9]{32}$/.test(x)).join())'
Invoke-RepsCurriculum validate $file
Invoke-RepsCurriculum status $db
Invoke-RepsCurriculum dry-run $db $file
```

Approval is an operator attestation tied to a reviewed digest. Use a separate reference for activation. It relies on controlled database access and does not authenticate the reviewer. The following example is for the supplied test bytes and a fresh selector only. Supply the actual reviewed digest if the file changes. A dry run reports the digest, planned insert or no change, and current selector. Install repeats validation and does not activate.

```powershell
$reviewed = 'a2896300136b74d1696fdf41a0b6b19e8def8ae6e22a8d4316f2aaebfde599ad'
Invoke-RepsCurriculum install $db $file $reviewed synthetic-only
Invoke-RepsCurriculum activate $db fixture-1 0 synthetic-activation
Invoke-RepsCurriculum status $db
# Optional rollback on that fresh fixture, after confirming revision 1
# Invoke-RepsCurriculum activate $db legacy 1 synthetic-rollback
```

For a later version, repeat validation, approval and installation with a new file and use the latest observed revision. Do not delete the old release. Verify a new case and an open pinned case after switching. Hosted operation, catalog writes and official content are outside this foundation.
