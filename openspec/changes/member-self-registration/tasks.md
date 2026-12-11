# Tasks: Member Self-Registration with Admin Approval

## Review Workload Forecast

| Field | Value |
|-------|-------|
| Estimated changed lines | ~2,800-3,100 total; 300-400 per PR |
| 400-line budget risk | Medium (PR 5 to PR 8 sit near the budget; split from the design's 6 slices to 8) |
| Chained PRs recommended | Yes |
| Suggested split | PR 1 -> PR 2 -> ... -> PR 8 |
| Delivery strategy | auto-chain |
| Chain strategy | feature-branch-chain |

Decision needed before apply: No
Chained PRs recommended: Yes
Chain strategy: feature-branch-chain
400-line budget risk: Medium

### Suggested Work Units

Tracker branch: `feat/member-self-registration` (only the tracker merges to main). PR 1 base = tracker; PR N base = PR N-1 branch. The flag `member_self_registration` defaults to false, so every slice is safe to merge.

| Unit | Goal | PR | Base |
|------|------|----|------|
| 1 | V18, domain, AccessGuard, activate CASE, reconciler test, OpenAPI enums (~350) | PR 1 | tracker |
| 2 | Saga generalization, RegisterMemberUseCase, gym reader (~380) | PR 2 | PR 1 |
| 3 | Public chain, controller, limiters, body limit, contract (~380) | PR 3 | PR 2 |
| 4 | Approve/reject, delete, purge (~380) | PR 4 | PR 3 |
| 5 | Tenancy flag backend + web settings section + i18n for it (~300) | PR 5 | PR 4 |
| 6 | Web queue, badge, approve/reject dialogs, i18n (~350) | PR 6 | PR 5 |
| 7 | Android register flow, repository, strings (~350) | PR 7 | PR 6 |
| 8 | Android pending/rejected screens, recheck, enum pin test (~300) | PR 8 | PR 7 |

Strict TDD: in every PR, RED (failing test) precedes GREEN (implementation), then REFACTOR. Each PR commits as work units (tests + code together) and ends green.

## Resolved inconsistencies

1. Gate precedence: the spec wins (identity-access A2). Gym denials (`GYM_INACTIVE`, `GYM_EXPIRED`) are checked BEFORE `ACCOUNT_PENDING_APPROVAL` / `ACCOUNT_REJECTED`. Design D15 (status first) is overridden; existing DISABLED/active ordering is untouched. Task 1.6.
2. Rejected 403 code is `ACCOUNT_REJECTED` everywhere (proposal's "rejected code" placeholder resolved).
3. Cap-reached refusal is 409 `REGISTRATION_QUEUE_FULL` (differs from 404 `REGISTRATION_UNAVAILABLE`, per spec).
4. Rate-limit refusal is 429 `REGISTRATION_RATE_LIMITED` with Retry-After; values (100/h global, 20/h per gym code, 5/h per gym+username) are design decisions, not spec.
5. Uniform refusal HTTP status (404) is kept; it is an open non-blocking question, covered by one test so a change is a one-line edit.
6. Spec says baselines live in `gym-saas-mvp/specs`; the delta specs are promoted there at archive, not edited during apply.

## PR 1: Schema, domain, guard, reconciler safety

- [x] 1.1 RED: Testcontainers test: a SELF row stuck in PENDING and FAILED is reconciled to AWAITING_APPROVAL and never ACTIVE (security-critical; spec "crashed registration never ACTIVE").
- [x] 1.2 RED: integration test: direct `UPDATE ... status='ACTIVE'` on a SELF row without `approved_at` violates the CHECK.
- [x] 1.3 GREEN: `V18__member_self_registration.sql` (origin, approved_at, widened status CHECK, `app_user_self_approved` CHECK).
- [x] 1.4 GREEN: `AppUser.kt` origin/approvedAt; `UserStatus` += AWAITING_APPROVAL, REJECTED; `JdbcAppUserRepository.activate` uses CASE on origin and `must_change_password = (origin='ADMIN')`.
- [x] 1.5 RED: `AccessGuard` unit tests: pending -> `ACCOUNT_PENDING_APPROVAL`, rejected -> `ACCOUNT_REJECTED`, gym denial wins over both.
- [x] 1.6 GREEN: `AccessGuard.kt` + `BlockedProblem` codes; `ProblemResponses` mapping.
- [x] 1.7 GREEN: OpenAPI enums (UserStatus, BlockedProblem); regenerate clients; verify V1-V17 checksums unchanged.

## PR 2: Saga generalization and use case

- [x] 2.1 RED: unit tests: `PasswordSource.Supplied` makes one attempt, `PasswordRejected` -> `removeLocal` + `PASSWORD_REJECTED`; Generated keeps 3 retries.
- [x] 2.2 RED: `RegisterMemberUseCase` tests: happy path -> AWAITING_APPROVAL, `mustChangePassword=false`, placeholder date = today in gym tz; PENDING not reused by resume.
- [x] 2.3 GREEN: generalize `ProvisionUserUseCase.kt` (origin, password source, `link()` re-reads row, `linkedAnyway` origin-expected status); `findStaleIds`/resume stay PENDING/FAILED only.
  - Note: `linkedAnyway` (ProvisionUserUseCase.kt:294) and the returned result (:304) must be origin-aware; add a lost-response test for SELF.
- [x] 2.4 GREEN: `GymBrandingReader.findRegistrationTarget(code)` + JDBC impl; new `RegisterMemberUseCase` under `TenantContext(gymId, null, SYSTEM)`.
- [x] 2.5 RED/GREEN: uniform refusal for unknown code, flag off, gym inactive, gym expired (4 causes, identical response).
- [x] 2.6 RED/GREEN: `toString` redaction on `RegisterMemberCommand`; RLS check with `TwoGymSeeder`.
  - Note: the `gym.member_self_registration` column the registration target reads landed in `V19__gym_member_self_registration.sql` (PR 2), so task 5.2 needs no migration, only the repository, use case, controller and contract. The RLS check in 2.6 is in `RegisterMemberUseCaseTest` (two seeded gyms) instead of `TwoGymSeeder`, which would have meant widening its constructor across the isolation suite. Replaying a registration without sending the password (task 3.5) is not supported by the saga yet: PR 3 must let a replay skip the password.

## PR 3: Public endpoint

- [x] 3.1 RED: security tests: `/registrations` ignores a bad bearer token; every other route still requires auth.
- [x] 3.2 GREEN: `RegistrationSecurityConfig` (`@Order(1)`, permitAll, no oauth2ResourceServer); `RegistrationController`; `RegistrationRequest` (redacted `toString`).
- [x] 3.3 RED/GREEN: extract `FixedWindowLimiter<K>` from `PasswordChangeLimiter` (existing tests stay green); `RegistrationLimiter` with a fake Ticker; 429 + Retry-After.
- [x] 3.4 RED/GREEN: soft cap of 50 open SELF rows in `begin()` -> 409 `REGISTRATION_QUEUE_FULL`.
- [x] 3.5 RED/GREEN: Idempotency-Key replay returns 200 without password; fingerprint excludes password; FAILED resumes with current password; `IDEMPOTENCY_KEY_REUSED`.
- [x] 3.6 GREEN: `/registrations` in `AccountBodyLimitFilter` (4KB), `Cache-Control: no-store`; test no password in logs (OutputCapture).
- [x] 3.7 GREEN: OpenAPI `Registration` contract; regenerate clients.
  - Note: the controller validates username, displayName and password (8..128) before any lookup.
  - Note: document that a same-key retry while FAILED or a stale PENDING resumes with the retrier's password.
  - Note (accepted risks): the limits are a cheap DoS lever by design (D9: a global 100/h and a 50-row cap, D10) and a leaked idempotency key lets its holder replay a registration or resume a failed one with their own password, so clients must send a random UUID per registration and treat it as secret. Review of PR 3 hardened the enumeration oracles: the key and display name are validated before the gym lookup, the per-username limit is counted before it, and a password-less first request answers like an unknown gym.

## PR 4: Approve, reject, delete, purge

- [x] 4.1 RED: approve requires `membershipValidUntil`, sets `approved_at` in the same tx, no Clerk call; reject; version fence; same-transition idempotent 200 else 409; cache eviction via `UserChanged`.
- [x] 4.2 GREEN: `ApproveRegistrationUseCase`, `POST /users/{id}:approve` and `:reject` in `UserAdminController` (GYM_ADMIN only).
  - Note: the approve statement must use `where status='AWAITING_APPROVAL' and origin='SELF'` plus the version fence.
- [x] 4.3 RED/GREEN: `UserLifecycleUseCase` delete of REJECTED and AWAITING (flip to REJECTED first); deactivate on either -> 409; REJECTED reserves username.
- [x] 4.4 RED: purge test: SELF AWAITING older than 14 days deleted locally then in Clerk; REJECTED not purged; Clerk failure logs `identity.registration.purge.orphan`.
- [x] 4.5 GREEN: `PurgeRegistrationsUseCase` + `RegistrationPurgeJob` (hourly, batch 50, SYSTEM).

## PR 5: Tenancy flag and web settings

- [x] 5.1 RED: tenancy tests: default false, gym admin toggles it, non-admin 403, V6 trigger unchanged.
- [x] 5.2 GREEN: `JdbcGymRepository`, gym update use case, PATCH `/gym` and `Gym`/`UpdateOwnGymRequest` `memberSelfRegistration`; migration column default false.
- [x] 5.3 RED/GREEN: web `SelfRegistrationSection` in `SettingsPage` (vitest); i18n x3 with parity test; orval regen.

## PR 6: Web queue and approval

- [x] 6.1 RED: vitest for queue badge in `AdminHome`, `UsersPage` filter, `ApproveRegistrationButton` (date required), `RejectRegistrationButton`, `UserDetailPage` states.
- [x] 6.2 GREEN: implement those components; i18n x3 parity.

## PR 7: Android registration

- [x] 7.1 RED: JUnit + Turbine for `RegisterViewModel` (201, 200 replay, 404, 409 codes, 422, 429) and `RegistrationRepository`.
- [x] 7.2 GREEN: `RegisterScreen`, `RegisterViewModel`, `RegistrationRepository`; auto sign-in after success; strings x3 with `StringParityTest`.

## PR 8: Android pending and rejected

- [x] 8.1 RED: `SessionInterceptor` maps 403 `ACCOUNT_PENDING_APPROVAL`/`ACCOUNT_REJECTED` to `BlockReason`; `SessionManager.recheck()` resets events and reloads. Compatibility note: UserStatus never reaches Android (OpenAPI `TrainerMember` has no status field); the backend `ProgressEndpointsTest` pins that only ACTIVE members are listed and that items carry no `status`, so no Android decode test is needed.
- [x] 8.2 GREEN: `SessionEvent`, `SessionInterceptor`, `SessionManager.recheck()`, pending/declined screens with Check again in `Screens.kt`; strings x3.
