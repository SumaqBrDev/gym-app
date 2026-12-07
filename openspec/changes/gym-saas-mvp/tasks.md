# Tasks: Gym SaaS MVP

## Review Workload Forecast

| Field | Value |
|-------|-------|
| Estimated changed lines | ~16,000-20,000 total; each PR targeted at <=400 authored lines (generated clients/goldens excluded) |
| 400-line budget risk | High (whole change); Medium per slice after splitting |
| Chained PRs recommended | Yes |
| Suggested split | 23 PRs: 1, 2a, 2b, 3a, 3b, 4, 5, 6, 7, 8, 9, 10, 11a, 11b, 12, 13a, 13b, 14, 15, 16, 17, 18, 19 |
| Delivery strategy | auto-chain |
| Chain strategy | feature-branch-chain |

Decision needed before apply: No
Chained PRs recommended: Yes
Chain strategy: feature-branch-chain
400-line budget risk: High


### Suggested Work Units

Tracker: `feat/gym-saas-mvp` off `main` (draft, no-merge PR). PR 1 base = tracker; every later PR base = previous PR branch. Each PR is independently verifiable and rollback = revert that PR. Commits are work units (tests stay with behavior). Strict TDD enabled from PR 2a onward (task 1.7).

| Unit | Goal | PR | Est. lines | Base |
|------|------|----|-----------|------|
| 1 | Backend scaffold, Compose, CI, test tooling | PR 1 | 350 | tracker |
| 2a | Flyway roles + gym table, tenant kernel, RLS | PR 2a | 380 | PR 1 |
| 2b | `@TenantId`, TenantJpaTransactionManager, isolation suite | PR 2b | 400 | PR 2a |
| 3a | JWT/JWKS validation, `app_user` mapping | PR 3a | 380 | PR 2b |
| 3b | PrincipalResolutionFilter, gym/user/membership enforcement | PR 3b | 400 | PR 3a |
| 4 | Account provisioning via Clerk Backend API | PR 4 | 400 | PR 3b |
| 5 | Superadmin API + dashboard | PR 5 | 350 | PR 4 |
| 6 | Web foundation | PR 6 | 400 | PR 5 |
| 7 | Superadmin web panel | PR 7 | 400 | PR 6 |
| 8 | Gym admin API | PR 8 | 400 | PR 7 |
| 9 | Gym admin web panel | PR 9 | 400 | PR 8 |
| 10 | Catalog + media API | PR 10 | 400 | PR 9 |
| 11a | Programs domain + CRUD | PR 11a | 380 | PR 10 |
| 11b | Assign, self-created, active program | PR 11b | 300 | PR 11a |
| 12 | Web catalog + programs | PR 12 | 400 | PR 11b |
| 13a | Workout logging API | PR 13a | 400 | PR 12 |
| 13b | Progress calculator + API | PR 13b | 400 | PR 13a |
| 14 | Body data + photos API | PR 14 | 350 | PR 13b |
| 15 | Android foundation | PR 15 | 400 | PR 14 |
| 16 | Android member core | PR 16 | 400 | PR 15 |
| 17 | Android member body/photos/programs | PR 17 | 400 | PR 16 |
| 18 | Android trainer | PR 18 | 400 | PR 17 |
| 19 | Hardening, deploy, smoke tests | PR 19 | 400 | PR 18 |

## Phase 1: Scaffold (PR 1)

- [x] 1.0 Root package / Android applicationId resolved: `com.stratai.gym.saas` (placeholder replaced everywhere).
- [x] 1.1 Create `backend/build.gradle.kts`, `settings.gradle.kts` (Spring Boot 4.2, Kotlin, Modulith, Testcontainers, openapi-generator) (Boot 4.2 per Initializr, see design D17; openapi-generator wiring deferred to first generated interface)
- [x] 1.2 Create `com.stratai.gym.saas.shared` kernel: `GymId`, `UserId`, `TenantContext`, `Clock` bean; app entrypoint
- [x] 1.3 Create `contracts/openapi/openapi.yaml` skeleton (`/me`, problem+json schema, error codes)
- [x] 1.4 Create `infra/docker-compose.yml` (Postgres) and `infra/.env.example` (S3 service deferred to PR 5: MinIO images are no longer publicly pullable, pick an S3-compatible alternative there)
- [x] 1.5 Create `.github/workflows/{backend,contracts}.yml` (build, test, `oasdiff`)
- [x] 1.6 Create `backend/src/test/.../architecture/` Modulith verify + ArchUnit domain-purity rules; smoke test `./gradlew test` passes
- [x] 1.7 Update `openspec/config.yaml`: `strict_tdd: true`, runner/test/build commands

## Phase 2: Tenancy core (PR 2a, PR 2b)

- [x] 2.1 RED: Testcontainers test, migrations apply as `gym_owner`, app runs as `gym_app` (no BYPASSRLS)
- [x] 2.2 GREEN: `db/migration/V1__roles_gym.sql` (roles, `gym` table, code regex, reserved `platform`, `(status, valid_until)` index) (tenant-management: Gym creation)
- [x] 2.3 RED/GREEN: gym code/username value-object rules (D11) in `tenancy.domain`
- [x] 2.4 RED/GREEN: RLS policy pattern + raw SQL as `gym_app` without `app.gym_id` returns 0 rows (identity-access: Tenant isolation) [PR 2a ends]
- [x] 2.5 RED/GREEN: `@TenantId` discriminator + `TenantJpaTransactionManager.doBegin()` `set_config` (D2, D3); `open-in-view=false`
- [x] 2.6 RED/GREEN: parameterized isolation suite harness (two seeded gyms; cross-tenant id -> 404 `NOT_FOUND`); fails when an operation lacks a case
- [x] 2.7 ArchUnit: web adapters call only `@Transactional` use cases

## Phase 3: Identity and enforcement (PR 3a, PR 3b)

- [x] 3.1 RED/GREEN: `V3__app_user_member_profile.sql` (V1 and V2 are taken) + role/gym null check; `identity` module persistence adapter
  - Note: `member_profile.trainer_id` is only guaranteed to be a same-gym user by the composite FK; the use case that assigns a trainer (provisioning/profile update) must verify `role = 'TRAINER'`. No DB trigger (decided in PR 3a review).
- [x] 3.2 RED/GREEN: JWT validation (JWKS via WireMock, `iss`, `exp`, `azp`) with locally signed RSA tokens (identity-access: Token verification)
- [x] 3.3 RED/GREEN: `GET /me` returning user, role, gym branding, language, flags (Local user mapping) [PR 3a ends]
- [x] 3.4 RED/GREEN: `PrincipalResolutionFilter` + Caffeine cache (TTL 60 s) with eviction on `GymStatusChanged`/`UserChanged` events
- [x] 3.5 RED/GREEN: `403 GYM_INACTIVE|GYM_EXPIRED|USER_DISABLED` using gym timezone (Gym status and expiry enforcement, Deactivated users)
- [x] 3.6 RED/GREEN: `PASSWORD_CHANGE_REQUIRED` allowlist and member read-only `MEMBERSHIP_EXPIRED` for non-GET (Member membership expiry)
- [x] 3.7 RED/GREEN: `identity.api.AccessPolicy.canReadMember` unit tests (Roles)

## Phase 4: Account provisioning (PR 4)

- [x] 4.1 RED/GREEN: CSPRNG 16-char password generator (account-provisioning: Generated password)
- [x] 4.2 RED/GREEN: `adapter/out/clerk` Clerk Backend API client behind `identity` port, WireMock tests (422 breached, 422 exists, 5xx)
- [x] 4.3 RED/GREEN: local-first provisioning use case, `Idempotency-Key`, compensation (Atomic provisioning, Username uniqueness)
- [x] 4.4 RED/GREEN: `POST /users`, `POST /users/{id}/password-reset`, `POST /me/password` + `must_change_password` flow (Password regeneration, Forced password change)
  - MUST publish `shared.UserChanged(userId)` whenever `must_change_password` changes (password reset, forced change). Until published, the principal cache (PR 3b) is stale for up to its 60 s TTL.
- [x] 4.5 RED/GREEN: PENDING/FAILED reconciler job as `SYSTEM` role; superadmin bootstrap CLI from `SUPERADMIN_BOOTSTRAP_*` env
  - MUST publish `shared.UserChanged(userId)` when the reconciler moves a user out of PENDING/FAILED (status change). TTL-only (60 s) staleness until then.

## Phase 5: Superadmin API (PR 5)

- [x] 5.1 RED/GREEN: `/platform/gyms` CRUD, `:activate|:deactivate`, validity (Gym creation, Gym update, activation and validity)
  - MUST publish `shared.GymStatusChanged(gymId)` on activate, deactivate and validity changes so blocking and unblocking take effect at once. Until then staleness is TTL-only (60 s).
- [x] 5.2 RED/GREEN: `POST /platform/gyms/{id}/admins` and `/platform/users/{id}/password-reset`
- [x] 5.3 RED/GREEN: `GET /platform/dashboard` metrics + 15-day expiring-soon list, no member PII (superadmin-dashboard)
- [x] 5.4 Add isolation-suite cases and OpenAPI paths for all new operations

## Phase 6: Web foundation (PR 6)

- [x] 6.1 Create `web/` Vite + React + TS + Tailwind (prototype tokens), Vitest, MSW; `.github/workflows/web.yml`
- [x] 6.2 Add `orval.config.ts` generating TanStack Query client from `contracts/`
- [x] 6.3 Create `src/features/auth` two-field login composing `{gymCode}_{username}` with Clerk React (Login with gym code and username)
- [x] 6.4 Create react-i18next `src/i18n/{es,en,pt-BR}.json` + missing-key test (localization: Translation completeness)
- [x] 6.5 Role-based lazy routes `/platform/*`, `/admin/*`; blocked-gym and forced-password-change screens

## Phase 7: Superadmin web (PR 7)

- [x] 7.1 Gym list/create/edit/activate forms in `src/features/platform` with tests
- [x] 7.2 Dashboard page with expiring-soon list; gym admin creation and password reset dialog (shows password once)
  - Follow-up (API gap): no endpoint lists a gym's admins with ids (the dashboard exposes usernames only), so the platform password reset is offered only where the id is known: the admin-already-created replay view of the create dialog. A listing endpoint (or ids in `adminUsernames`) would allow reset from the gym page. Resolved on the API side by `GET /platform/gyms/{id}/admins` (`listGymAdmins`, PR 8a); the web adoption is a follow-up.

## Phase 8: Gym admin API (PR 8)

- [x] 8.1 RED/GREEN: `PATCH /gym` branding and language; logo via media port stub (Branding and language)
  - The timezone is superadmin-only (Branding and language: a gym admin MUST NOT edit it), so `PATCH /gym` edits only name and language and publishes no `GymStatusChanged`: the timezone changes only through `PATCH /platform/gyms/{id}` (`ManageGymsUseCase`), which owns that publication. A database trigger (V6) refuses a change of code, status, valid_until or timezone unless the role is SUPERADMIN or SYSTEM.
  - Logo: `PATCH /gym` does NOT accept `logoMediaId` (strict body, 400). No media port stub exists yet; the logo is linked to the gym by the media endpoints of PR 10 (Branding and language: Upload logo, Logo rejected), which also own the `gym/{gym_id}/` key prefix and the 2 MB/format limits.
  - Per the spec, a GYM_ADMIN attempt to change `timezone`, `validUntil`, `status` or `code` answers 403 FORBIDDEN; any other unknown property stays 400 VALIDATION_FAILED.
- [x] 8.2 RED/GREEN: `/users` trainer/member list, update, deactivate, delete (Deactivate and delete users)
  - MUST publish `shared.UserChanged(userId)` on update, deactivate and delete. Until then staleness is TTL-only (60 s).
  - Done (PR 8b, first slice): `GET /users` (filter by role/status, search `q` over username and display name, `limit`/`offset` page with `total`), `GET /users/{id}`, `PATCH /users/{id}` (display name only; strict body) with `UserChanged` on rename. Only TRAINER and MEMBER rows are listed; an admin target is 403, another gym's user 404.
  - Done (PR 8c): `POST /users/{id}:deactivate` (local DISABLED under the version fence and `UserChanged` first; a trainer's members are unassigned (A3); then the Clerk ban outside any transaction; PENDING/FAILED is 409; repeating it for a DISABLED user retries the ban; no reactivation, the spec has none) and `DELETE /users/{id}` (MEMBER only, a trainer is 403: block, then Clerk delete, then remove the local rows under the fence, publishing `UserChanged` and `shared.MemberDeleted(userId, gymId)`, which has no listener yet; a Clerk failure is 503 and leaves the member DISABLED for a retry).
  - Ban is best effort: a Clerk 402 (plan without bans) or an outage does not fail the deactivation because the local status already blocks the user (`PrincipalResolutionFilter`); a warning with ids only is logged and the same request retries it. The Clerk ban endpoint is verified against the Clerk docs and WireMock only, not a live instance.
- [x] 8.3 RED/GREEN: `PUT /members/{id}/trainer` and `/membership` (Member assignment and validity)
  - MUST publish `shared.UserChanged(memberUserId)` when membership validity changes (it is part of the cached principal). TTL-only (60 s) staleness until then.
  - Done (PR 8d): `PUT /members/{id}/trainer` (`{trainerId: uuid | null}`; the path id must be a MEMBER of the gym, else 404; the trainer must be an ACTIVE TRAINER of the same gym, else 400 `VALIDATION_FAILED`, the same answer for another gym's trainer and an unknown id; the trainer row is locked `FOR UPDATE` so it cannot race a deactivation, which is covered by a test that parks the assignment on that lock) and `PUT /members/{id}/membership` (`{validUntil: date}`, past dates accepted to expire on purpose, bounded to 2000-01-01..2100-12-31; publishes `UserChanged(memberId)`). Both return `ManagedUserDetail`, have strict bodies, and do not touch the member's version (plain overwrites; a bump would fence out the member's own password change).
  - Assigning a trainer publishes no event: the cached principal holds no trainer and a trainer's access to a member is read from the assignment.
  - Carry-overs from PR 8c: a Clerk ban that did not happen is logged at ERROR (`identity.ban.unavailable`, `identity.ban.failed`) and `POST /users/{id}:deactivate` now answers `DeactivatedUser` (`ManagedUserDetail` plus `banned`); a delete whose local removal conflicts after Clerk deleted the account answers 409 saying the account is already deleted and a retry finishes; the role is decided on the locked row in deactivate and delete.
- [x] 8.4 Add isolation cases; branding delivery in `/me` (Branding delivery to clients)
  - Isolation cases for every Phase 8 operation (`getUser`, `updateUser`, `listUsers`, `deactivateUser`, `deleteUser`, `assignMemberTrainer`, `setMemberMembership`, `updateMyGym`); branding in `/me` was delivered with 3.3 and PR 8a.

## Phase 9: Gym admin web (PR 9)

- [x] 9.1 Branding settings page (logo upload, language, timezone) with tests
  - PR 9a done: `/admin/settings` edits name and language (`PATCH /gym`), shows code and time zone read-only (platform-managed), refreshes `/me`. 
  - PR 12a done: logo upload (`GYM_LOGO`, shared `useMediaUpload`/`MediaPicker`) then `PATCH /gym {logoMediaId}` and `/me` refetch; the logo (`/me` `gym.logoUrl`) shows in the settings page and the admin header. The platform gym edit page has no upload (superadmin cannot upload a gym logo yet) and cannot show it: `Gym` has no `logoUrl`.
- [x] 9.2 Trainers/members management pages: create, regenerate password, assign trainer, membership validity
  - PR 9a: only the `/admin/*` shell (header with gym name, sign-out, nav) and shared `ResetPasswordDialog` exist. PR 9b: Members/Trainers nav + users list (filters/search/paging), detail, create, regenerate password, rename, deactivate (`banned` warning), delete member, assign trainer, membership validity.
  - PR 9b done: Members/Trainers nav (`/admin` index goes to members), users list per role (status filter, debounced search, limit/offset paging, total), detail (status, must-change-password, trainer name, membership end), create dialog (Idempotency-Key per body, one-time password, in-flight/beforeunload guard), regenerate password, rename (`PATCH /users/{id}`). PENDING for PR 9c: deactivate (with `banned` warning), delete member, assign trainer (`PUT /members/{id}/trainer`), membership validity (`PUT /members/{id}/membership`). Left unticked until 9c.
  - PR 9c done: deactivate (confirmation, `banned:false` warning, retry via "Deactivate again"), delete member (type the username; 503 and provider-already-deleted 409 guidance, back to list), assign/unassign trainer (ACTIVE trainers via `listUsers`, debounced search, 100 max with narrow-search hint, 400 -> not available), membership end date (2000-01-01..2100-12-31, past date warns read-only); browser Back/Forward blocked while a one-time password is shown or generating. Phase 9 closes except the 9.1 logo upload (after PR 10).
  - API gap: delete 409 has no dedicated code (all `CONFLICT`), so the web matches the detail text "already deleted in the identity provider"; no trainer search by name in the detail and no endpoint listing a trainer's members.
  - API gap: user detail carries only `trainerId` (no trainer name), so the detail page fetches the trainer with a second `GET /users/{id}`; a trainer's member count/list is not exposed.
  - API gap: `/me` exposes only `gym.logoMediaId` (no URL), so the header shows the gym name without the logo until the media API (PR 10).

## Phase 10: Catalog and media API (PR 10)

- [x] 10.1 RED/GREEN: `V7__media_object.sql` (V3 was taken), `media` presign/complete/HEAD with SeaweedFS Testcontainers (MinIO images are not pullable; R2 in production) (exercise-catalog: Media upload and access); links the gym logo on the backend (`logoMediaId` on `PATCH /gym` and `PATCH /platform/gyms/{id}`, signed `logoUrl` in `/me`); the logo upload UI of 9.1 is still pending in the web app
- [x] 10.2 RED/GREEN: `GET /exercises?muscleGroup&equipment&q` with locale translation fallback (Search and filter, localization: Translated server content); the spec also filters by equipment, and `GET /exercises/{id}` serves the fetch-by-id scenario
- [x] 10.3 RED/GREEN: custom exercise CRUD per gym; `/platform/exercises` global (V9 tables, V10 seed of 20 exercises); a custom delete is a hard delete until 10.4 routes used exercises to archive (Global catalog, Custom exercises per gym)
- [x] 10.4a RED/GREEN: media cleanup job (PR 10c): expired PENDING uploads and unreferenced READY media are reaped after a grace period through `media.api.MediaReferenceChecker` (tenancy: gym logo, catalog: exercise media) and V11 foreign keys; a replaced logo or exercise media and a deleted custom exercise leave their media to the job; `clearMedia` on `PATCH /exercises/{id}` removes an exercise media (exercise-catalog: Media upload and access)

## Phase 11: Programs API (PR 11a, PR 11b)

- [x] 11.1 RED/GREEN: `V12__programs.sql` (V4 was taken; program, program_day, program_exercise with RLS, cascade from the member, `member_profile` active program key with ON DELETE SET NULL (active_program_id)) + domain: distinct weekdays 1..7, soft-removed exercises (training-programs: Program structure, Weekly schedule mapping)
- [x] 11.2 RED/GREEN: `/members/{id}/programs` CRUD with edit/delete semantics (Editing and deleting programs); the staff (GYM_ADMIN, assigned TRAINER) writes and the member reads, an edit retires what it leaves out and a delete archives and clears the active program [PR 11a ends]
- [x] 11.3 RED/GREEN: trainer assignment, member self-created (`source=SELF`) with AccessPolicy (Assigning programs, Self-created programs, Visibility)
- [x] 11.4 RED/GREEN: `PUT /members/{id}/active-program` setting `active_program_since` (Active program)
- [x] 10.4b RED/GREEN: exercise deletion vs usage -> archive: a custom exercise used by a program is archived instead of deleted, one nobody uses is deleted (exercise-catalog: Deletion and usage); through `catalog.api.ExerciseUsage`, implemented by `programs` (done in PR 11a)

## Phase 12: Web catalog and programs (PR 12)

- [x] 12.1 Catalog browse/create pages with media upload for admin and superadmin
  - Gym admin side done in PR 12b (`/admin/exercises`: list, detail, create, edit, delete). Superadmin side done in PR 12c (`/platform/exercises`: paged list with Retired badge and trilingual preview, create, edit, retire).
  - API gaps found in 12b: `PATCH /exercises/{id}` cannot clear a description (the form does not send an emptied one); list items carry no usage count, so the delete dialog cannot say whether the exercise will be archived or removed.
  - API gaps found in 12c: `GET /platform/exercises` has no muscle-group, equipment or search filters and there is no `GET /platform/exercises/{id}`, so the page pages the list and previews/edits from list items; `PATCH /platform/exercises/{id}` has no `clearMedia`, so global media can only be replaced.
- [x] 12.2 Program builder (days by weekday, exercises, sets/reps) and assignment to members
  - Done in PR 12d (first slice): member detail "Programs" section, program view `/admin/members/:id/programs/:programId` (Monday-first days, sets x reps, retired exercises marked, SELF read-only note), builder + create `/admin/members/:id/programs/new` (client validation mirroring backend, searchable picker, button reordering, unsaved-changes guard, 409 `TOO_MANY_PROGRAMS` message). Finished in PR 12e: edit `/admin/members/:id/programs/:programId/edit` (PUT replaces the whole program, exercise ids kept, snapshot adopts a newer server copy while untouched and blocks Save with a Reload notice when dirty, 5xx/network says retry is safe), and delete with confirmation (warns when it is the member's active program). SELF programs get neither Edit nor Delete.
  - API gaps found in 12d: the shared `ErrorCode` enum lacks `TOO_MANY_PROGRAMS` and `MEMBERSHIP_EXPIRED` (the former has its own problem schema, the latter is only named in descriptions); a 400 carries only `VALIDATION_FAILED`, so server-side violations cannot be mapped to fields; `GET /members/{id}/programs` is unpaged (capped at 20 per source by the backend).
  - API gap found in the 12d review: `POST /members/{id}/programs` accepts no `Idempotency-Key`, so a retry after a timeout or network error can create a duplicate. The web app mitigates it by marking the member's program list stale and telling the admin the program may exist, with a link to check the list before retrying.
  - API gap found in 12e: `GET /members/{id}/programs/{programId}` has no ETag or version, and `PUT` has no `If-Match`, so a concurrent edit is detected only by comparing refetched content client-side; two admins saving at once is last-write-wins.

## Phase 13: Workout and progress (PR 13a, PR 13b, PR 13c)

- [x] 13.1 RED/GREEN: `V13__training.sql` (V5 in the original plan; V12 was the latest); log/unlog exercise with `scheduled_date` today or yesterday else 422 `LOG_DATE_NOT_ALLOWED` (workout-tracking: Log completed exercise, Log date rules)
- [x] 13.2 RED/GREEN: attendance endpoint, `GET /members/{id}/today` with make-up, read-only enforcement (Attendance, Today's workout view, Read-only and tenancy) [PR 13a ends]
- [x] 13.3 RED/GREEN: `PeriodResolver` week Mon-Sun / calendar month in gym tz, DST/UTC edge tests (progress-metrics: Periods)
- [x] 13.4 RED/GREEN: `ProgressCalculator` planned/executed/percent cap, `NO_PROGRAM`, `NO_PLAN` (spec names; the design said `NO_ACTIVE_PROGRAM`/`NOTHING_PLANNED`), mid-period switch (Planned count, Executed count, Percentage and cap, No-program and zero-plan states, Switching the active program mid-period)
- [x] 13.5 RED/GREEN: SQL `ProgressReadModel`, `GET /members/{id}/progress`, attendance metric, `GET /trainer/members?include=monthlyProgress` (Attendance metric, Access and tenancy, Trainer overview). PR 13b done: SQL read model, `GET /members/{id}/progress`, attendance metric, access and isolation. PR 13c done: `GET /trainer/members?include=monthlyProgress` (TRAINER only, assigned ACTIVE members, capped at 200; `identity.api.TrainerRoster`, batch `ProgramSchedule.findAll` and `ProgressReadModel.countsOfMany`, constant statement count) [PR 13b ends; PR 13c closes 13.5 and phase 13]

## Phase 14: Body data and photos API (PR 14)

- [x] 14.1 RED/GREEN: no migration (V3 `member_profile` already has the columns; the planned `V6__body.sql` is not needed); `GET/PATCH /members/{id}/body` (body-tracking: Body data). PR 14a: height 80-250 cm, weights 20-400 kg, at most 2 decimals, null = unchanged, member writes, member/assigned trainer/admin read, `no-store`; `identity.api.AccessPolicy.canWriteMemberBody`. Column ownership of `member_profile`: identity writes the trainer, membership and active program columns; body writes height, weights and avatar (see design.md). Numbers must be JSON numbers (a string is 400)
- [x] 14.2 RED/GREEN: photos list/create/delete with presigned GET (Progress photos, Profile photo). PR 14b: V14 `progress_photo` (composite FK to app_user on delete cascade, media FK, RLS); `GET/POST /members/{id}/photos` (newest 200, `items`, `taken_at` from the Clock, a client `takenAt` is 400), `DELETE /members/{id}/photos/{photoId}` removes the row and then the object at once (best effort, the cleanup retries; spec wins over the 24h-grace wording); avatar through `avatarMediaId` on PATCH body and `avatarUrl` on GET body; `media.api.MediaRef.ownerUserId`, `MediaDiscarder` and a `MediaReferenceChecker` for photos and avatars
- [x] 14.3 RED/GREEN: access matrix (member, trainer, admin) and `MemberDeleted` cascade (Privacy and access, Deletion with member). The photo rows cascade from `app_user`, so no listener is needed; the media they leave unreferenced is reaped, object included, by the cleanup job (tested end to end through `DELETE /users/{id}`)

## Phase 15: Android foundation (PR 15)

- [x] 15.1 Create `android/` multi-module (`:app`, `:core:{network,auth,designsystem,i18n,analytics}`) using confirmed applicationId; `.github/workflows/android.yml`
- [x] 15.2 Generated Retrofit client module from `contracts/`; OkHttp token interceptor with 403 code routing
- [x] 15.3 Clerk Android sign-in screen (gym code + username), blocked and change-password screens
- [x] 15.4 PostHog `identify(localUserId)` + `group("gym", gymId)`, no PII; `values-{es,en,pt-rBR}`; branding from `/me`

## Phase 16: Android member core (PR 16)

- [x] 16.1 `:feature:home` today's workout and make-up banner (ViewModel tests with Turbine)
- [x] 16.2 `:feature:training` active program view and exercise logging
  - Note: the app never blocks a tap on its cached expired flag. A refused write (403 MEMBERSHIP_EXPIRED) rolls back and shows the banner; a successful write clears it (a read does not: the server answers reads for expired members). PR 16b seeds the flag from the explicit membership the backend exposes on `/me`.
- [x] 16.3 `:feature:progress` week/month percentage; expired-membership read-only banner
  - Note: `GET /me` now reports `membership { validUntil, expired }` and `activeProgramId` for a MEMBER (additive); the app seeds the banner from it up front and keeps the 403 MEMBERSHIP_EXPIRED fallback.

## Phase 17: Android member extras (PR 17)

- [x] 17.1 `:feature:body` body data entry and photo upload/list/delete (cache keyed on `mediaId`)
  - Note: fourth bottom-bar tab "Body". Pictures are always re-encoded to JPEG on the phone (EXIF location dropped, size fitted to the 8 MiB / 5 MiB limits); the upload goes straight to the signed URL through a client without the session interceptor. The generated client is patched to send decimals as JSON numbers (the generator quotes them). API gap: the body PATCH cannot clear a value (null means unchanged), so a blank field is left as is.
- [x] 17.2 Own programs: create self program and set active
  - Note: `:feature:programs` (opened from the Training tab): list with Trainer/Self and Active badges, set/clear active with a confirmation when switching, create/edit/delete for SELF programs only, one builder for create and edit (weekday days, debounced exercise search, sets/reps, up/down reorder, validation mirroring the backend, unsaved-changes guard). Edits keep the `id` of untouched exercises. Create has no `Idempotency-Key`: after a network/5xx failure the builder warns the program may exist. After set active the session re-reads `/me`; Compose UI is untested on the JVM.

## Phase 18: Android trainer (PR 18)

- [x] 18.1 `:feature:trainer` member list with monthly progress
  - Note: replaces the trainer placeholder; the list shows each assigned member's percent or NO_PROGRAM / NO_PLAN state for the month, a client-side search, a refresh button, an empty state and error/retry. Also fixes the generated client sending `include=MONTHLY_PROGRESS` instead of `monthlyProgress` (enum query values are now sent by their wire value).
- [x] 18.2 Assign program to member; member progress detail view
  - Note: the member detail shows progress (week/month), today's workout read-only and the programs (Trainer/Self/Active). "Assign a program" reuses the program builder from `:feature:programs`, now aimed at a target member and limited to TRAINER programs (trainers create, edit and delete only those; they cannot set the active program). Create has no `Idempotency-Key`, so a network/5xx failure warns that the program may exist already. Body data and photos for trainers are not in the app yet (the API allows trainer read); Compose UI is untested on the JVM.

## Phase 19: Hardening (PR 19)

- [x] 19.1 Create `infra/compose.prod.yml`, `infra/Caddyfile`; document Ubuntu VM deploy and Clerk username rules (up to 47 chars)
  - Note: `backend/Dockerfile` (JDK 21 build, JRE 21 alpine runtime, non-root, actuator healthcheck), `infra/compose.prod.yml` (postgres 16 private, backend private, caddy 80/443; R2 instead of SeaweedFS; required vars via `${VAR:?}`; run with `--env-file infra/.env.prod`), `infra/Caddyfile` (web on `APP_DOMAIN`, API on `API_DOMAIN`: an API host, not a `/api` prefix, because Retrofit drops a base-URL path for absolute operation paths; HSTS, nosniff, Referrer-Policy, a Clerk-compatible CSP, zstd/gzip, `/actuator` blocked), `infra/Dockerfile.caddy` (web build copied into Caddy), `infra/postgres/init-roles.sh` (non-superuser `gym_owner` with CREATEROLE), `infra/DEPLOY.md` (VM, firewall, Tailscale, env vars, first run, backups, upgrades and rollback, Clerk and R2 notes). Backend: only `GET /actuator/health[/**]` exposed and unauthenticated; the `gym_app` password is applied after every migrate by a Flyway callback as a SCRAM verifier from `DB_APP_PASSWORD`. Clerk username: the real maximum is 20 + 1 + 30 = 51 (superadmin 9 + 30 = 39), not 47; it fits Clerk's documented 4-64 but the dashboard limits (max >= 51) must be confirmed on the production instance, see `infra/DEPLOY.md`. Update (PR 20c): Clerk refuses dots in usernames (verified live), so the username rule is `^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$` (V15 replaces `app_user_username_format`) and a Clerk `form_username_*` rejection is `422 USERNAME_REJECTED`. CI builds the backend image (no push). Update (PR 20a): the web is hosted on Netlify (`web/netlify.toml`, CSP generated into `dist/_headers` by the postbuild script); Caddy serves only `API_DOMAIN` with a plain `caddy:2-alpine` image, `infra/Dockerfile.caddy` and `APP_DOMAIN` are gone, and `CLERK_ALLOWED_PARTIES` holds the Netlify origin.
- [x] 19.2 Verify full isolation suite covers every OpenAPI operation; expiry UX pass on web and Android
  - Note (PR 19b): the isolation suite already enforced coverage in both directions (`IsolationSuiteTest` and `IsolationCoverageTest`: an operation without a case, or a case for a removed operation, fails). Verified by removing the `getUser` case: the coverage test fails (RED). Added a guard that pins the exemption allow-list (`getMe`, `changeMyPassword`: no client-supplied id) and requires a reason for each. The cases run at use-case level against two seeded gyms (not over HTTP). Expiry UX: Android already showed the blocked screens (GYM_INACTIVE, GYM_EXPIRED, USER_DISABLED) and the read-only/renewal banner on an expired membership (training, programs, body, progress, home; tests in each `*ViewModelTest`, `SessionInterceptorTest`, `MembershipSeedingTest`). Web gap fixed: a request refused with a blocked code after `/me` had loaded left a generic error; the query client now re-reads `/me` so the gate shows the blocked screen (`queryClient.test.ts`). Also in this PR: `POST /me/password` is limited to 5 attempts per user every 15 minutes (in memory, Caffeine); 429 `TOO_MANY_PASSWORD_ATTEMPTS` with `Retry-After`, own problem schema, translated in web and Android.
- [x] 19.3 Playwright E2E smoke: onboard gym -> admin login -> create member -> member logs -> progress (Clerk dev testing tokens)
  - Note (PR 19c): `e2e/` (own package.json): Playwright + `@clerk/testing` (`clerkSetup` in global setup, `setupClerkTestingToken` per page). Superadmin onboarding (gym + admin), member password change, program, active program and the workout log use the API with Clerk session tokens created through the Backend API (dev instance only; the member side is Android in production). The web admin is driven in the browser: sign in, forced password change, sign in again, create member (one-time password), assigned program visible. The web admin has no progress view, so progress is asserted on `GET /members/{id}/progress` as the gym admin. Without `CLERK_SECRET_KEY`, `CLERK_PUBLISHABLE_KEY`, `E2E_SUPERADMIN_USERNAME`, `E2E_SUPERADMIN_PASSWORD` the live test skips and 4 configuration tests still run. Unique gym code per run (`e2e` + timestamp), Clerk users deleted at the end. CI job `e2e.yml` (secrets `E2E_CLERK_SECRET_KEY`, `E2E_CLERK_PUBLISHABLE_KEY`, skips on forks and without secrets, `contents: read`). NOT verified live: no Clerk development keys were available, so selectors and the Clerk session calls are checked only by typecheck and `--list`; run it once with real keys.
- [ ] 19.4 Create `.env.example` completeness check; switch Clerk prod instance and R2 bucket config notes
  - Partial (PR 19a): the Clerk production and R2 notes are in `infra/DEPLOY.md`. Still to do: the `.env.example` completeness check, and the operator must add these to `infra/.env.example` (agents cannot write `.env*`): `APP_DOMAIN`, `API_DOMAIN`, `POSTGRES_DB` (optional, `gym`), `POSTGRES_SUPERUSER_PASSWORD`, `DB_APP_USER` (optional, `gym_app`), `VITE_CLERK_PUBLISHABLE_KEY`, `S3_REGION` (optional, `auto`), `SUPERADMIN_BOOTSTRAP_USERNAME`, `SUPERADMIN_BOOTSTRAP_DISPLAY_NAME` (first run only). Already used by the dev compose file and expected present: `DB_OWNER_USER`, `DB_OWNER_PASSWORD`, `DB_APP_PASSWORD`, `S3_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `CLERK_FRONTEND_API`, `CLERK_ALLOWED_PARTIES`, `CLERK_SECRET_KEY`. Android (Gradle properties, not env): `apiBaseUrl`, `clerkPublishableKey`, `posthogApiKey`, `posthogHost`.
