# Legacy school-identity ambiguity guard

Implemented on `fix/a7-legacy-school-identity` from merged backend baseline `8e0c8a2987025bdf29296b2ca33583d53c1b61e0` (PR #195). This is a focused legacy authorization correction, not canonical activation or migration.

## Behavior

`LegacySchoolIdentity` verifies trusted records against the existing School repository before legacy authorization can use them:

- A stored `tenantSchoolId` must be nonblank, exact, refer to an existing School with the same exact ID, and agree with the record's existing school label. Conflicting, malformed or unknown IDs never fall back to labels.
- An unbound legacy record requires exactly one independently persisted School matching its label. Missing or ambiguous School lookup fails closed. Nothing is written back or adopted.
- Actor account, actor profile, target student and case/guidance owner must resolve to the same exact identity. Matching labels alone cannot override a conflict.
- Fully bound same-owner records can remain accessible even if another School shares the display name. An operation accepting only a school label cannot choose between duplicate Schools and remains denied.
- Existing roles, teacher roster/guidance relationships, student-self limits, enabled/archive checks and historical-author restrictions still apply after identity validation. Identity equality alone grants no access.

The guard is applied in `UserContextService` and `WorkflowAccessService`, including recorded communications, guidance administrator/author paths, student-self access and punishment-author fallback. Office-referral projection retains the existing stored owner when invoking inherited case checks. Student query/admin/mutation, guidance and tracked-behavior callers pass the persisted record instead of discarding its owner into a label. ISS/detention rows require both student and case authorization on the legacy path too.

The helper is read-only. It does not assign IDs, backfill records, change a School, clear conflicts, enable canonical adapters or change the deployment configuration. Existing isolated canonical services and activation guards are unchanged. No frontend API or response DTO change is required.

## Verification, 2026-11-21

- Combined focused security/unit cohort: **463 passed**, zero failures, errors or skips.
- Additional account setup, assignment lifecycle, global catalog and controlled billing security cohort: **112 passed**, zero failures, errors or skips. These are test executions, including inherited security scenarios under their own test-class configurations.
- Offline tenancy/inventory/planner/executor contracts: **139 passed**, zero failures or skips.
- `git diff --check`: passed.

New regression coverage exercises distinct same-label Schools, exact ID conflicts, ambiguous/missing/malformed identity, mismatched account/profile membership, mixed bound/unbound records, supported unique-school legacy access, role and relationship denials, student-self access, inherited punishment/office paths, archived-student historical-author restrictions, guidance ownership, and report-row case authorization. HTTP tests cover the real security chain and services with mocked repositories. Existing legacy security fixtures now provide explicit persisted School identity rather than an authorization context supported only by matching strings.

All checks used Java 17, offline Maven, one active processor and one test fork; Node contracts ran with test concurrency one. Repositories/providers were mocked for the backend cohorts. No Docker, MongoDB, Atlas, deployed service or live provider was accessed. Full disposable-Mongo acceptance and browser tests were not rerun; earlier acceptance evidence is not represented as a new run.

Reproduce from this branch using a Java 17 shell, the cached Mockito agent and the normal Maven wrapper:

```powershell
$env:JAVA_HOME='C:\Program Files\Zulu\zulu-17'
$env:MAVEN_OPTS='-XX:ActiveProcessorCount=1 -Xmx768m'
$agent='-DargLine=-XX:ActiveProcessorCount=1 -Xmx512m -javaagent:C:\Users\cahar\.m2\repository\org\mockito\mockito-core\5.17.0\mockito-core-5.17.0.jar'
.\mvnw.cmd test -o '-Dtest=LegacySchoolIsolationTest,WorkflowSecurity*,UserContextServiceTest,LegacyStaffIdentityTest,CanonicalAccountContextTest,CanonicalOwnershipTest,TenantRootBoundaryTest,IsolatedCanonicalActivationGuardTest,StudentApiSecurity*,DisciplinaryCreationSecurity*,GuidanceBehaviorSecurity*,SchoolConfigurationSecurity*,RosterSecurity*,CurrencySecurity*,UserAdministrationSecurity*,CanonicalAccountContextSecurity*,TenantPreparationSecurity*,StudentQueryServiceTest,StudentAdminServiceTest,StudentMutationServiceTest,GuidanceServiceTest,TrackedBehaviorServiceImplTest' $agent '-DforkCount=1' '-DreuseForks=true'
.\mvnw.cmd test -o '-Dtest=AccountAccessSecurityTest,AssignmentLifecycleSecurityTest,AssignmentLifecycleEmailEnabledSecurityTest,InfractionCatalogSecurityTest,InfractionCatalogSecurityEmailEnabledTest,StripeCheckoutSecurityTest' $agent '-DforkCount=1' '-DreuseForks=true'
$tests=@(Get-ChildItem scripts/tenancy -Filter '*.test.cjs' | ForEach-Object FullName)
node --test --test-concurrency=1 @tests
```

## Remaining gates and resume

Missing or ambiguous deployed identity can now result in a support-review denial. Actual deployed prevalence is unknown; no live data was inspected. Canonical ownership readiness, historical provenance, deployed conditional migration, drained writers/workers, recovery and activation remain separately gated. This patch does not make name-only legacy data ready for canonical cutover.

Review this local commit before any push, merge or deployment. The next local verification candidate is disposable-Mongo/full-process restart acceptance of this branch, followed by separately approved release review. Before using Docker, record bounded metadata and isolate a newly identified fixture; never reuse unknown persistent volumes. Do not execute Atlas inventory or enable enforcement as part of this review.

Shutdown-safe: YES. All task-owned test processes exited; no container, server or database was started. No terminal session needs to stay alive.
