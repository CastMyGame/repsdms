# V1 discipline policy and release boundaries

## Implemented in 3B.3F.8

Use four levels at every school. Provision with four and reject maximum changes even in mixed currency requests. Historical school fields remain readable and have no effect on progression. No migration runs. Public provisioning remains disabled.

For a student and exact category at the current school, take the highest CLOSED next-level counter and bound the new lookup to 1–4. A counter of five after an escalation is bookkeeping, never a fifth intervention. Do not rewrite earlier counters, names, pins or settings. The legacy query excludes unverifiable school matches. Review missing school labels and historical spelling mismatches before rollout.

Resolve once. The catalog level drives automated work at 1–3 and office escalation at 4. Enable guided and reflection support and verify approved templates before rollout. The closed escalation ledger is distinct from the open office record. Follow [reflection approval before closure](assignment-lifecycle.md#level-4-approval-before-office-closure). Direct office referrals, concerns, shout outs, incomplete work and guidance are outside ordinary progression. The legacy escalation email uses only the current description. Staff history stays in the authorized application.

## Release dependencies

Do not roll this phase out alone. The existing escalation path can require another reflection on a repeat. It cannot safely distinguish initial and subsequent incidents from a capped counter. The linked office and discipline records also have separate notification paths. Do not enable delivery on the strength of classification tests.

* **3B.3F.9** — Serialize decisions by school, student, category and cycle. Persist an initial handoff marker and case link atomically with incident creation. Store actor-scoped action ID and payload digest, return identical replays and reject conflicting reuse. Give each distinct incident one notification intent. Verify guardian links and staff scope before dispatch. Exclude answers and remediation. Test parallel requests, retries and cross-school attempts.
* At levels 1–3 decide CFR before template resolution. Preserve the original work and record the repeat with school, student, category, level, teacher, description and precise timestamp. Notify about outstanding work, pending review or revision as applicable. Keep CFR in history only, without work, progression, review or closure. Preserve obsolete links.
* Every subsequent Level 4 incident gets its own office case, even while the first remains open. No CFR or second mandatory reflection. Only the initial case depends on mandatory approval. On a new incident allow an optional offer after 14 school-local calendar days from last issuance or offer, provided none is outstanding. Label it optional. Allow student decline or authorized staff dismissal of unstarted offers with actor, time and reason. Retain the original offer date for cooldown. Preserve any started work. Submitted work always requires review, even after office closure. Never reset progression for an offer.
* **3B.3F.10** — Reconcile legacy unpinned work and ambiguous histories before controlled deployment. No blanket backfill or curriculum activation here.

## Proposed academic cycles for 3B.4

No semester or school-year boundary model, discipline reset job or cycle key was found. The scheduled notification worker does not reset progression. Today's queries span history.

Use approved non-overlapping school-local date ranges with an IANA zone and immutable cycle IDs. Configure semester or year mode. Resolve the inclusive start and exclusive end once from the accepted incident instant inside the serialized decision. Persist the cycle ID on each incident and related work. Reject missing or overlapping boundaries for staff correction. Resolve retries against the original action before recalculating the date. A new key naturally starts at one without destructive or duplicate scheduled resets.

Keep old obligations actionable and reportable in their original cycles. Closing them must never increment the new cycle. Scope CFR, handoff and cooldown to the same key. Test midnight, DST, concurrent boundary requests and prior-cycle reviews.

Owner decisions before implementation include calendar ownership, default reset mode, timezone and break coverage, late-entered incidents, effective dates for calendar edits, and how to classify undated legacy records. Recommend prospective calendar changes and an explicit legacy bucket until reviewed.
