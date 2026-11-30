# Legacy assignment-template identity

The legacy path must not authorize a template from its creator's current school
display name alone. Two persisted Schools can share that name. Canonical adapters
remain optional and are not enabled by this correction.

`LegacyTemplateIdentity` validates stored template evidence read-only:

- `tenantSchoolId`, when present, must identify an existing School exactly.
- A stored `schoolId` must agree with that owner. Without a canonical owner it
  must resolve to an existing School ID or an independently unique School label.
  A real School ID cannot be reinterpreted as a conflicting display label.
- A recorded creator must have consistent, enabled staff account/profile evidence
  in that School. Current membership cannot supply a missing template owner.
- Verified global system templates have no tenant, school or user creator. They
  retain their existing read policy and cannot be edited by school staff.

The same check protects direct detail/catalog/search, read/write authorization,
bindings, resolver selection, pinned templates and assignment-work snapshots.
Existing cases pass their stored record ownership into the resolver instead of
only a display label. Student/role/relationship and existing case checks still
apply independently. An unavailable original template is not silently replaced.

New legacy templates and new bindings with omitted school input retain a reference
to an already verified School ID. No School IDs are generated, no canonical owner
is adopted and existing ownership fields are not rewritten. Canonically owned
records retain the existing repository prohibition on legacy hard deletion.

Some older templates will intentionally become unavailable: creator-only records,
ambiguous labels, missing Schools, invalid IDs, or conflicting creator evidence
require owner review. Existing bindings without reliable school evidence also
require review. Creator transfers/deletion/disablement can make a historical
snapshot unavailable; current membership must not infer historical ownership.
Original data and submissions remain preserved. This change does not approve
automatic repair, migration or enforcement activation.

`LegacyTemplateWorkflowMongoTest` uses the existing isolated application fixture,
real Mongo repositories/services and intercepted providers. Its initializer
explicitly disables all four canonical adapters and enforcement. Tests assert
adapter absence and application class origin, including same-label cross-school
CRUD/application rejection, unique legacy compatibility, role restrictions,
historical case access and ISS/detention reporting. Selected successful reads and
rejected operations compare full synthetic persistence snapshots.

Run with Java 17 and the existing disposable replica-set infrastructure at the
explicit `REPS_TENANCY_TEST_MONGODB_URI` accepted by `IsolatedCanonicalBootstrap`.
Never point that fixture at a reusable database or live service. Use the existing
Mockito agent configuration when required by the local JVM. Shutdown and retain
task-owned resources according to the workspace checkpoint; never prune unrelated
Docker storage.
