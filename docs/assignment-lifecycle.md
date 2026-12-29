# Disciplinary assignment lifecycle

Office referrals **do not have student assignments**. An authorized school administrator/principal handles their consequences and closure individually. No automatic referral-code-to-assignment mapping is introduced.

## Confirmed defects addressed

- Creation used teacher binding → school binding → system default, while student retrieval used a different teacher query and school template lookup. Retrieval ignored `assignmentTemplateId`, so changing a binding could change already issued work.
- Exact Mongo `active=true`/`scope=SYSTEM_DEFAULT` predicates excluded legacy structured records with absent fields, despite Java read defaults. Infraction/email matching was not normalized, and school IDs and school names were used inconsistently. These are confirmed compatibility failure modes; the particular deployed records were not read, so their exact metadata still needs owner verification.
- Only `mapIndex` was saved. Answers lived in React state; reading answers were not recorded, and exploratory responses could skip two questions. Reloading resumed an index without its answers.
- Submission used student email plus infraction, chose the first open case, and could close with an empty answer list. Rejection rewrote the description rather than maintaining independent work/history.
- Office-referral loading was explicitly unwired in the student player, while UI/API paths still offered student assignment actions.

## Selection and binding

One resolver serves issuance: active authorized teacher binding, school binding (including an existing applicable `SCHOOL_DEFAULT` template), then a verified system default. Explicit invalid bindings do not silently fall through. Multiple distinct defaults/bindings are actionable conflicts. Teacher/infraction keys use trim, whitespace normalization and case folding; school-name/ID aliases use the persisted school record. Explicitly inactive templates remain unavailable.

Legacy structured templates with absent active/scope fields use existing Java defaults on read. Missing question IDs are generated **in the case snapshot only**. Unknown ownership is never assumed to be system ownership. The global legacy `assignments` collection is not automatically migrated or substituted for `assignment_templates`.

New ordinary disciplinary cases store `assignmentTemplateId` plus an immutable template snapshot in `assignmentWork`. A repeat saved as CFR has no separate assignment, and the original OPEN or PENDING case keeps its work. Historical CFR snapshots stay stored but cannot be opened or changed through the assignment endpoints. Special concern/shout-out/incomplete-work paths and direct office referrals do not gain template assignments. Automatic Level 4 escalations follow the reflection rule below. An invalid level is not replaced with the maximum level. Resolution/configuration failure preserves the disciplinary case with `assignmentWork.state=UNAVAILABLE`; the frontend warns that attachment needs staff attention.

Catalog edits cannot change the questions already issued. If a draft's original template is removed/deactivated or no longer authorized for its school, student editing/submission stops with an unavailable message; authorized staff may explicitly recover it. Already submitted work remains reviewable against its original snapshot, including after catalog retirement. No alternative template is selected automatically. Every new submission/recovered draft retains its own template snapshot.

## API and persistence

- `GET /assignments/v1/cases/{punishmentId}` returns case status, availability/recovery indication and saved work. GET never repairs or writes records.
- `PUT /assignments/v1/cases/{punishmentId}/save|submit|review|bind` takes `version` and a stable `actionId`; draft/submission bodies include `answers` keyed by question ID and `currentQuestionId`.
- Written answers use `text`; selections use actual `optionIds`, not client-provided correctness booleans; reading retries use `retryText`. The backend enforces required answers, length/selection constraints, configured grading and the existing normalized-word-coverage retry rule.
- `review` takes `decision=ACCEPT|REJECT` and feedback; rejection feedback is required. `bind` requires `templateId` and `confirmRestart=true`; legacy progress/pending recovery also requires an explanation.
- Draft, position, history and state live together in the case document. Writes compare the existing case revision, increment work/case versions and return HTTP 409 on conflicts. Exact retries reuse their action ID/digest; they do not repeat a successful transition or notification. A stale or changed request cannot overwrite newer work.
- Required-notification intents and trusted conversation/actor metadata are included in the same atomic case update for submission/review. Provider transports are not invoked by this API. Existing email gates/defaults remain unchanged.
- Limits protect embedded Mongo documents: at most 200 questions, a 256-KiB template snapshot, a 64-KiB answer payload, 20,000 characters per written/retry answer, 100 history entries and an 8-MB work record. Exceeding a limit fails explicitly without deleting saved history.

## Completion policy

For Level 1–3 cases, a template with only `READING_MC` questions and at least one required question can complete automatically. A correct selection or the existing configured copy-text retry satisfies a reading question. Optional questions remain optional. The server applies this policy to the case's pinned template, independent of who authored it or how the resolver selected it.

Templates can explicitly request `STAFF_REVIEW` or `AUTOMATIC`. An automatic preference still requires an eligible reading-only template. Open-ended reflections, exploratory radio questions, mixed templates, and templates with no required questions go to staff review. An omitted policy retains inference for clearly gradable legacy reading templates. Legacy work that already entered review keeps that workflow. Existing `PENDING` and closed cases retain their status and history. There is no backfill. Older template editors that omit the field preserve the existing explicit setting on update.

A validated automatic submission stores the answers and pinned template in its history with outcome `AUTO_COMPLETED`, then completes the work and closes the referral in the same revision-checked update. The update advances discipline history once and uses the existing student `COMPLETED` notification intent when enabled. Retries of a committed action return the saved result. The completion policy controls the outcome of a validated submission. Future automated scoring, attempts, timers, and corrective scenarios can extend validation and the case work independently of the policy.

| Work state | Case status | Allowed next actions |
| --- | --- | --- |
| ASSIGNED / IN_PROGRESS | OPEN | Student save/submit. An eligible automated submission completes and closes the case. |
| SUBMITTED | PENDING | Authorized staff accept/reject |
| REJECTED | OPEN | Student revise/save/resubmit |
| COMPLETED | CLOSED | Read-only history |
| UNAVAILABLE | Existing status retained | Authorized explicit recovery; never student completion |

Persisted identity, account state, school and student/case relationships authorize access. Students can save/submit only their own work. Review/recovery uses the existing recorded-participant/admin policy; a roster association alone is not review permission. Principal-only office closure uses persisted administrator authorization regardless of email gates. Unsafe global maintenance/deletion routes and index-only assignment writes cannot bypass these rules.

## Legacy compatibility and rollback

No migration, index creation, backfill, template rewrite or database command runs at startup. Existing descriptions, answer-history maps, case IDs and completion history remain unchanged. A bound legacy OPEN case with index zero and no previous submission history can initialize work on its first explicit save; a nonzero index, prior submissions or an unbound case requires staff-confirmed recovery. Answers that the old client never persisted cannot be reconstructed. Historical template content versions were not stored: a bound legacy case can retain its original template ID, but the pre-edit content cannot be reconstructed from source. Recovery is an explicit state transition and keeps original record/history. Closed legacy cases are not reopened automatically.

The old student submit-by-infraction API returns 409 rather than selecting an arbitrary case or closing empty work. New-work review uses the case API; authorized legacy staff approval remains available. Legacy rejection requires explicit recovery rather than rewriting descriptions. Office student submit/index/reject APIs refuse assignment actions; principal closure remains available and repeated closure is safe.

The Phase 3B.3A student UI can ship before the automatic-completion backend. It displays the saved server state for both reviewed and automatic outcomes. Coordinate deployment and reload old browser tabs before enabling the backend change so students see the correct confirmation. For a rollback to pre-lifecycle writers, disable assignment editing and retain all new fields and history. No automatic rollback data deletion is supplied.

## Guided restorative learning

Guided templates opt in with `guidedFormatVersion: 1`. Each Level 1–3 template has five single-choice primary questions with introductory context and four choices. Each primary has a separate four-choice corrective scenario and explanation. A teacher-default binding uses the same resolver as a system default. The existing reading, copy-text, and staff-review formats retain their lifecycle. No routine assigns this format to an existing template or rewrites a pinned snapshot.

`PUT /assignments/v1/cases/{id}/guided` uses the existing revision and action ID. The request identifies the current question, stage, and attempt. A correct answer commits and advances in the same write. An incorrect corrective answer still requires the timed explanation and explicit Continue action. An explicit retry starts a new attempt only after failure. The student view provides the current stage, with the explanation answer available after an incorrect corrective response. A primary answer earns credit once. Corrective work unlocks advancement without changing the score. The student completes all activities before seeing the score. At 80% or higher, the same revision-checked write records the pass and closes the referral. A failed attempt stays on the same open referral, and its history is retained on retry.

A new guided attempt saves a separate shuffled order of stable option IDs for each primary and corrective question. The server grades the submitted ID against the pinned definition. Reading or resuming work does not reshuffle. Earlier attempts with no saved order retain the pinned presentation order. The optional `randomizeGuidedAnswers: false` template setting supports fixed order for future authoring flows.

The explanation defaults to 60 seconds, with a validated optional duration on the pinned template. A single viewer can accrue credit from consecutive server-timestamped observations at most two seconds apart. The first observation, a long gap, or a viewer change earns no credit. Explicit pause releases the viewer and retains earned time. The browser sends observations only while visible and pauses on hide or navigation. A lost pause can leave a lease active for up to two seconds. A browser can report visibility but the server cannot verify attention. These controls use no surveillance or external tracking. An authorized accommodation interface is future work.

### Question banks

`guidedFormatVersion: 2` uses `learningObjectives` in place of the flat `questions` list. Each required objective supplies an identifier and title, one or more `primaryVariants`, and an objective-local `correctiveScenarios` pool. A primary variant lists the scenario IDs it can use. Primary IDs are unique across the bank, scenario IDs are unique within their objective, and option IDs are unique within a question or scenario. The optional `guidedQuestionCount` defaults to five and must match the number of objectives. Four choices, one correct choice, introductory context, and a corrective explanation are required. This validates structure and coverage, while authors review equivalent difficulty and educational appropriateness.

Issuance selects and stores one primary variant and linked corrective scenario per objective along with the option order. A finished unsuccessful attempt is the only student path to another selection. Retries prefer primary variants and corrective scenarios the student has not seen on that case, then avoid the immediately prior selection when alternatives are eligible. A corrective scenario counts as seen when the student reaches it. One-variant objectives, and objectives that exhaust their variants, reuse eligible content. The assignment keeps the full original template snapshot and the ID selections for every attempt. Reads, replays and timer updates use the saved selection. Student responses provide the current question through the same player contract and omit the question bank from case snapshots and template aliases.

Version 1 guided templates retain their existing flat questions, corrective scenarios, and option order. Existing attempts require no backfill. Legacy copy-text and optional teacher review remain available through their original formats. A missing version 2 selection requires explicit staff recovery rather than selecting on read.

`reps.assignments.guided-enabled` defaults to `false`. The loopback acceptance fixture enables it explicitly. Leave it disabled outside approved test environments until the curriculum and release requirements are met. Roll back by disabling the setting and retaining the pinned templates and case history.

### Teacher authoring and restorative resolution

Teacher authoring reuses the scoped template and default-binding endpoints. Ordinary teachers can read REPS defaults, create a private authored copy, and edit their own templates. Removing a teacher override restores the normal school and system lookup order. New guided assignments default to five objectives, four options, 80% to pass, and a 60-second explanation. Authored guided definitions support a passing percentage from 1 to 100 and an explanation from 1 to 600 seconds. These settings are part of the pinned template. Legacy automatic copy-text uses its existing per-question validation. Explicit review uses the existing submission, acceptance, and rejection workflow.

`PUT /assignments/v1/cases/{id}/resolve` accepts the existing version and action ID, `confirmResolution: true`, and a nonblank reason in `feedback`. The endpoint requires a verified teacher who authored the case, the existing case permissions, and a pinned eligible open automated Level 1–3 assignment. It atomically records `STAFF_RESOLVED`, the resolving teacher, timestamp and reason, closes the referral and increments its progression count once. Student responses omit the private staff resolution note. Scores and committed answers remain untouched. A concurrent pass or staff resolution uses the same case revision, so one closure wins. Completed manual resolutions remain readable to authorized staff, even if the catalog entry is later retired.

The original referral description is the first description entry. A teacher submission may personalize deliberately inserted placeholders before sending the request. The request text is otherwise stored verbatim and preserved by both completion paths. The authorized history views render the entries as text and display their line breaks.

## Verification and operational limits

Automated verification uses mocked persistence/providers, real Spring Security chains and real Spring Mongo document conversion. It is not a real MongoDB/browser end-to-end test. Before pilot use, verify two-tab conflicts, real disposable Mongo compare-and-set behavior, refresh/sign-out recovery, mobile rendering and one complete synthetic teacher–student–staff loop without live email. No database or provider was contacted during this work.

Owner-only read-only metadata diagnostic for the previously reported infractions (not executed here):

```javascript
db.assignment_templates.find(
  {infractionName: {$regex: "^(Horseplay|Dress Code|Inappropriate Language)$", $options: "i"}},
  {_id:1, infractionName:1, level:1, active:1, scope:1, createdBySystem:1, createdByUserId:1, schoolId:1}
)
```

Check corresponding binding IDs, school-name/ID aliases and question-schema compatibility without modifying records. Do not infer that any unknown-owned template should be made globally visible. Legacy authoring/migration screens that write the global `assignments` collection remain intentionally blocked; use authorized structured-template authoring/recovery instead.
# Teacher authoring release control

`reps.assignments.custom-authoring-enabled` defaults to `false` independently of guided learning. With the flag disabled, authoring and override writes are rejected and new referrals select the REPS system default. Existing pinned work remains attached to its original assignment. Staff can still recover a case with an authorized REPS default. Enable custom authoring only in approved test environments.

## Level 4 approval before office closure

This rule supersedes independent closure. A required reflection and its automatically escalated office referral form one case. Escalation already records discipline progression. Neither review nor office closure repeats that progression.

New required escalations persist requiredReflectionCaseId on the office record at issuance, even when template resolution fails. Older cases with a reflectionOfficeId link also require approval. Direct office referrals and pre-feature cases without either link retain their previous workflow. Turning off review cannot waive an existing requirement.

1. The administrator may inspect the incident and interventions immediately. Assigned, in-progress, submitted and revision-requested work blocks closure. A revision requires resubmission.
2. The originating teacher or one authorized same-school administrator approves the submitted version. The terminal COMPLETED state needs an ACCEPTED latest submission with reviewer and timestamp. Approval leaves the office record open.
3. An administrator records remediation and closes via POST /officeReferral/v1/closeId. Both closure implementations verify eligibility before saving. An early close receives HTTP 409. Refresh after approval before retrying. A competing request can succeed only after committed approval. Version checks protect each write. Incident, feedback, reviewer and office resolution attribution remain distinct.

If configuration blocks closure, check the school, student, teacher, case link and approved Level 4 template. Restore review access if disabled. Use authorized assignment recovery where available. Escalate inconsistent links to support. Never remove a requirement to force closure.

GET /assignments/v1/cases/reflections lists active cases with submissions first. Approved cases await office closure. Add ?history=true for authorized closed history. historicalException identifies closure without verified approval. Include both string and ObjectId office IDs in audits. Preserve these records and student work for owner review without retroactive approval or reopening.

## Explicit recovery of historical ordinary work

For an unavailable, nonarchived OPEN level 1–3 case, the recorded teacher or authorized same-school administrator may inspect recovery choices in Assignment work. Open a usable original directly. When a restart is necessary, prefer a verified original reference. A matching name alone is insufficient evidence of the old assignment. Choose the exact active release entry or an authorized matching legacy template, enter a staff reason, and confirm a fresh attempt. The case revision, action receipt, prior index, previous work, selected pin and version, actor, reason and timestamp are preserved atomically. Legacy responses remain historical. Recovery never grades old answers against replacement questions. No recovery is offered for a CFR, a concern, an archived or submitted case, or a level 4 office record. Escalate identity gaps or inaccessible existing work for review. Do not rewrite historical students or bypass template ownership.
