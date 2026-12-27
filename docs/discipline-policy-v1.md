# V1 discipline policy and release boundaries

## Implemented in 3B.3F.8

Use four levels at every school. Provision with four and reject maximum changes even in mixed currency requests. Historical school fields remain readable and have no effect on progression. No migration runs. Public provisioning remains disabled.

For a student and exact category at the current school, take the highest CLOSED next-level counter and bound the new lookup to 1–4. A counter of five after an escalation is bookkeeping, never a fifth intervention. Do not rewrite earlier counters, names, pins or settings. The legacy query excludes unverifiable school matches. Review missing school labels and historical spelling mismatches before rollout.

Resolve once. The catalog level drives automated work at 1–3 and office escalation at 4. Enable guided and reflection support and verify approved templates before rollout. The closed escalation ledger is distinct from the open office record. Follow [reflection approval before closure](assignment-lifecycle.md#level-4-approval-before-office-closure). Direct office referrals, concerns, shout outs, incomplete work and guidance are outside ordinary progression. The legacy escalation email uses only the current description. Staff history stays in the authorized application.

## Incident lifecycle in 3B.3F.9

Each ordinary batch requires a stable X-REPS-Action-Id UUID. Send special and direct workflows separately. Retry the same body and ID after an uncertain result. Use a fresh ID for a distinct incident, even when the description matches. A changed payload with an existing actor/action receipt returns 409. The service rechecks access on replay.

MongoDB replica-set transactions are required. The discipline_actions collection stores an actor/action key and payload digest. A write to discipline_scopes serializes decisions by school, student, category and cycle before reading history. Both use the existing unique _id index. The transaction commits the incident, any associated office row, notification intent and receipt together. Transient conflicts retry the entire authorized decision. On failure, verify by replaying the same action. Do not delete receipts or reset counters. Standalone daily MongoDB cannot exercise these writes.

* An unresolved OPEN or PENDING intervention at levels 1–3 takes priority over catalog and assignment lookup. A CFR records originalInterventionId, incidentAt, reporting details and the state at the incident. It carries no new work, review, completion or closure. Ambiguous active originals require staff review. Historical metadata is left intact.
* The first Level 4 office row has requiredReflectionCaseId and the reverse link. The original approval check remains authoritative. Missing templates or disabled review require support. Do not remove links to unblock an office case.
* Later incidents persist as SUBSEQUENT with independent office remediation. The closed discipline ledger is not evidence of reflection approval. Only the initial office case is gated. The previous 3B.3F.8 restriction on repeat escalation is superseded.
* A new incident can offer optional work starting on the 14th calendar day after the most recent issuance or offer, including declined or dismissed offers. Outstanding work suppresses another offer. No background generation. Use the school disciplineZone IANA identifier. Legacy schools without a zone use UTC until configured. Verify zones before rollout. An unknown historical issue date suppresses offers pending review.
* Students accept or decline OFFERED work. The originating teacher or a same-school administrator can dismiss an unstarted offer. Decisions retain actor and instant. Accepted work follows normal submission and authorized human review. Optional work remains available after office closure. A decline, dismissal or approval moves it to history.
* The discipline record owns the CREATED notification. The linked office record does not enqueue another creation notice. Departmental review and remediation remain private. A later office closure is a separate event. Dispatch requires the existing notification and delivery gates. Reconcile all captured pending intents before enabling delivery. Never point a test dispatcher at live recipients.

### Verification and rollout

Run the focused service and security suites. For the transaction failure and collision test, start the disposable rs0 on loopback port 27019 and run Maven with -Dreps.test.disciplineReplica=true -Dtest=DisciplineReplicaTest test. The test uses a unique scratch database. No official package installation is needed.

Pair with the lifecycle UI. Integrate the backend first and keep dispatch disabled. Before rolling back application code, pause new incident writes and review any open optional or subsequent links. Older code can treat reverse links as mandatory. Preserve all cases and receipts. Historical recovery, real calendar configuration, hosted compatibility and delivery approval remain separate gates.

## Proposed academic cycles for 3B.4

No academic boundary model or discipline reset job was found. Current incidents store disciplineCycle = legacy. Missing keys join only this legacy cycle. Replace the shared legacy key in both the decision and closed-counter queries with the resolved period ID, persist that ID on the office link and include it in history filters. Keep the receipt lookup independent of today’s period. The scheduled notification worker does not reset progression.

Use approved non-overlapping school-local date ranges with an IANA zone and immutable cycle IDs. Configure semester or year mode. Resolve the inclusive start and exclusive end once from the accepted incident instant inside the serialized decision. Persist the cycle ID on each incident and related work. Reject missing or overlapping boundaries for staff correction. Resolve retries against the original action before recalculating the date. A new key naturally starts at one without destructive or duplicate scheduled resets.

Keep old obligations actionable and reportable in their original cycles. Closing them must never increment the new cycle. Scope CFR, handoff and cooldown to the same key. Test midnight, DST, concurrent boundary requests and prior-cycle reviews.

Owner decisions before implementation include calendar ownership, default reset mode, timezone and break coverage, late-entered incidents, effective dates for calendar edits, and how to classify undated legacy records. Recommend prospective calendar changes and an explicit legacy bucket until reviewed.
