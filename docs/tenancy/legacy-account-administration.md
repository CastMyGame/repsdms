# Legacy account administration identity

An administrator's valid account/profile proves only the actor's school. It does
not authorize a target account or employee merely because display labels match.

Legacy administration now reuses the existing read-only school-identity guard:

- `WorkflowAccessService.sameAccountSchool` checks a uniquely resolved target
  account, its persisted student/staff profile, and the verified actor/profile.
  Each canonical ID must resolve independently and agree. Missing, malformed,
  conflicting or ambiguous required evidence fails closed.
- `UserAdministrationService` applies those checks to account lists, role/status
  changes, employee directory/read/edit/admin operations and roster targets. A
  linked account/profile must agree before related writes. Staff-reference checks
  cannot borrow a different school's guidance/admin account.
- Invitation, student setup and student-access status checks use the same account
  identity rule. Public password-reset/credential completion behavior is unchanged.
- Label-addressed bulk provisioning requires an independently unique School and
  validates all active source profiles/existing accounts before starting inserts.
  New legacy profiles are also blocked when their only available persisted owner
  representation would be an ambiguous label.

Existing roles, self-administration restrictions, student/staff separation,
revocation ordering and fixed-field repository updates remain intact. The backend
has no supported global/super-administrator bypass: ADMIN remains school-scoped;
SUPERADMIN is not a supported role assignment. No cross-school permission is
inferred from that label. Canonical-adapter branches are unchanged.

No ownership IDs are assigned or rewritten, no records are migrated and no
canonical enforcement is activated. A null canonical ID can still be supported by
an independently existing unique School; a conflicting ID never falls back to a
name. Orphan account administration/setup without the required profile now needs
owner review. An orphan employee profile with reliable ownership can still be
archived by its own school's administrator without inventing an account.

`LegacyAdministrationMongoTest` uses the existing synthetic application fixture,
real controllers/services/repositories and intercepted providers. It explicitly
disables canonical adapters, asserts class provenance and compares full synthetic
database snapshots for denied operations. It covers duplicate labels, owner/profile
conflicts, roles/status/setup, directories, roster changes and provisioning. These
tests are not live ownership inventory or a proof against every concurrent owner
change between a read and a fixed-field write.
