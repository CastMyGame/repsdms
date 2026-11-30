# Legacy staff-budget reset identity

The school-scoped administrator reset at `PUT /employees/v1/{school}` must not
authorize selected employee wallets by display-label equality. The requested label
still has to identify the actor's independently supported unique School.

`CurrencyService.resetSchool` validates every active employee selected by the
legacy label query through `UserAdministrationService.requireEmployeeAdmin`
before wallet updates inside the existing transaction. This reuses the shared
account/profile school-identity checks: conflicting, malformed, missing required
or ambiguous identity evidence denies the whole batch. Null canonical IDs remain
supported when an independently existing unique School resolves ownership. An
independently owned orphan employee retains the existing administration policy.

Legacy reset writes additionally match the validated stored `tenantSchoolId`
(including null for independently supported legacy data), school, active status
and previous balance. No owner is assigned or rewritten. Receipt replay rechecks
each returned target through the same administration guard even when the work
callback is skipped. Canonical adapter behavior is unchanged.

Existing ADMIN restrictions, archived-employee exclusion, reset-to-five amounts,
receipt namespace, transactional rollback and identical-action replay remain.
This is not canonical activation, historical receipt ownership migration, a new
global-admin policy or a guarantee against every concurrent account/profile edit.

`LegacyCurrencyResetMongoTest` uses the real security/controller/service and Mongo
transaction paths with canonical adapters explicitly absent and synthetic-only
data. Denials compare full fixture snapshots, including receipts and balances.
The existing currency and legacy authorization regressions remain applicable.
