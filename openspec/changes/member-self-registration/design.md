# Design: Member Self-Registration with Admin Approval

## Technical Approach

The existing local-first provisioning saga gains two variants: the password is either generated or supplied by the caller, and the account has an origin, either `ADMIN` or `SELF`. A public `POST /registrations` runs in its own JWT-less security chain. It resolves the gym by code as `SYSTEM`, applies the abuse controls, and then runs the saga for that gym. The saga creates the Clerk user with the member's own password and settles the row to `AWAITING_APPROVAL`, not `ACTIVE`.

Approval and rejection only change local state, fenced by the row version. They make no Clerk call. The rule "SELF never reaches ACTIVE without approval" is enforced in three places:

1. The one `activate` SQL statement, shared by the saga and the reconciler.
2. A DB CHECK constraint.
3. A dedicated test.

## Architecture Decisions

| # | Topic | Choice | Rejected | Why |
|---|-------|--------|----------|-----|
| D1 | Approval marker | Two new columns on `app_user`: `origin text not null default 'ADMIN' check (origin in ('ADMIN','SELF'))` and `approved_at timestamptz`. Constraint `app_user_self_approved check (origin <> 'SELF' or status <> 'ACTIVE' or approved_at is not null)`. | A `target_status` column; a Kotlin-only check | Origin is a fact that never changes. The CHECK makes a bypass impossible even through a future buggy path. |
| D2 | Settled status | `activate()` sets `status = case origin when 'SELF' then 'AWAITING_APPROVAL' else 'ACTIVE' end` and `must_change_password = (origin = 'ADMIN')`. | Separate `activate` methods for each caller | The reconciler calls the same method, so it inherits the rule without knowing about it. |
| D3 | Statuses | Add `AWAITING_APPROVAL` and `REJECTED` to `UserStatus` and widen the CHECK constraint. `findStaleIds` and `resume` stay limited to PENDING/FAILED. | Reusing `PENDING` | The reconciler treats PENDING as stale and would settle it after PT2M. |
| D4 | Password source | `PasswordSource.Generated` keeps the current 3 retries. `PasswordSource.Supplied` makes one attempt; `PasswordRejected` triggers `removeLocal` and then `ProvisioningException.PasswordRejected`, which returns 422 `PASSWORD_REJECTED`. `link()` re-reads the row instead of hardcoding ACTIVE, and `linkedAnyway` compares against the expected status for the origin. | A copied saga | One compensation path to keep correct. |
| D5 | Public security | A separate `SecurityFilterChain` with `securityMatcher("/registrations")` and `@Order(1)`, `permitAll`, stateless. It has no `oauth2ResourceServer` and no `PrincipalResolutionFilter`. | A `permitAll` entry in the main chain | In the main chain a stale or invalid bearer token would turn the call into a 401, or into the gate's 403. The separate chain ignores `Authorization` completely. |
| D6 | Tenant binding | Gym lookup by code goes through identity's own native reader (`GymBrandingReader.findRegistrationTarget(code)`, the existing pattern) as `SYSTEM_CONTEXT`. The saga then runs under `TenantContext(gymId, null, SYSTEM)`, mirroring `provisionGymAdmin`; the `GymMismatch` guard still holds. | A tenancy `@NamedInterface`; a fake MEMBER context | Respects Modulith boundaries as identity already does, and adds no new role. |
| D7 | Idempotency | Client keys are stored as `registration:` + key, the same idea as `PLATFORM_KEY_PREFIX`. The fingerprint covers role, origin, username and displayName only: it excludes the password and the placeholder date. A replay returns 200 with the current status. A FAILED row resumes with the password of the current request. | Including the date in the fingerprint | The placeholder changes every day, so a later retry would be refused as a different request. A password must never be hashed into persistent state. |
| D8 | Uniform refusal | Unknown code, flag off, gym inactive and gym expired all return the same 404 `REGISTRATION_UNAVAILABLE` and do the same work. | Distinct codes | Avoids an oracle that reveals whether a gym exists or what state it is in. |
| D9 | Rate limits | Extract `FixedWindowLimiter<K>` (Caffeine) from `PasswordChangeLimiter`. Limits, in this order: global 100/h, per normalized gym code 20/h (checked **before** the lookup, so unknown codes are counted the same), per gym+username 5/h. Over a limit: 429 `REGISTRATION_RATE_LIMITED` with `Retry-After`. Limits fail open on restart and assume a single instance (documented). | A per-IP limit | `server.forward-headers-strategy` is not configured, so behind the proxy every request shares one IP. A shared store is out of scope. |
| D10 | Pending cap | Inside `begin()`, in the same transaction, count the gym's SELF rows in AWAITING_APPROVAL/PENDING/FAILED. At 50 or more: 409 `REGISTRATION_QUEUE_FULL`. This is a soft cap. | An advisory lock | The per-code limiter bounds how far concurrent requests can overshoot. |
| D11 | Placeholder expiry | `member_profile.membership_valid_until` = today in the gym's timezone at request time. The real date is set at approval. | A nullable column | Keeps NOT NULL. The status gate blocks access long before the date matters. |
| D12 | Approve / reject | `POST /users/{id}:approve` takes `{membershipValidUntil}`; `POST /users/{id}:reject` has no body. Only a GYM_ADMIN may call them, through the `findManaged` / `findByIdForUpdate` pattern of `UserLifecycleUseCase`. Approve: AWAITING_APPROVAL becomes ACTIVE, with `approved_at=now()` and the date set in the same transaction. Reject: AWAITING_APPROVAL becomes REJECTED. Both are version-fenced, publish `UserChanged` (which evicts the principal cache) and return `UserDetail`. Repeating the same transition is an idempotent 200; any other state is 409 `CONFLICT`. | Client-supplied versions | Matches `:deactivate`. |
| D13 | Delete | `blockForDeletion` accepts REJECTED as already blocked. An AWAITING_APPROVAL row is first flipped to REJECTED (fenced), so an approval racing with the deletion loses. `deactivate` on either status returns 409. | Deleting AWAITING directly | Without the flip, an approval could land after Clerk deleted the account. |
| D14 | Purge | `PurgeRegistrationsUseCase` runs hourly as `SYSTEM`, in batches of 50, on rows that are SELF, AWAITING_APPROVAL and older than 14 days by `created_at`. In each row's transaction it takes a lock, re-checks and deletes the row locally; the idempotency key is removed by `on delete cascade`. It then deletes the Clerk user best-effort. If that fails, it logs `identity.registration.purge.orphan` with ids only. | Deleting in Clerk first | Deleting locally first fails closed: an approval can no longer happen and an orphaned Clerk user cannot pass the gate. |
| D15 | Gate order | AccessGuard keeps checking status first. It returns `ACCOUNT_PENDING_APPROVAL` and `ACCOUNT_REJECTED` before any gym check. | Checking the gym first | Follows the existing code, and the pending screen stays stable. |
| D16 | Gym flag | `gym.member_self_registration boolean not null default false`. It is not a protected column (the V6 trigger is unchanged). Tenancy `updateBranding` and the `PATCH /gym` contract gain the field. | A platform-only flag | The proposal says the GYM_ADMIN toggles it. Off by default exposes no existing gym. |
| D17 | Secrets | `RegistrationRequest` and `RegisterMemberCommand` override `toString`. The body is limited to 4 KB because `/registrations` is added to `AccountBodyLimitFilter`. Responses are `Cache-Control: no-store`. The password is never echoed back. | — | Same discipline as `ProvisionResult.Created`. |

## Data Flow

```
Android ──POST /registrations (Idempotency-Key)──> RegistrationChain (no JWT)
  -> BodyLimit -> RegistrationController -> RegisterMemberUseCase
       validate(400) -> limiter global/code (429) -> [SYSTEM] findRegistrationTarget(code) (404 uniform)
       -> limiter gym+username -> bind (gym, SYSTEM) -> ProvisionUserUseCase(origin=SELF, Supplied)
            begin: claim key + cap(409) + insertPending(origin SELF, placeholder date)
            Clerk createUser(gym_user, password) -> activate() => AWAITING_APPROVAL
  <- 201 {userId, status} / replay 200
Android -> Clerk sign-in -> GET /me -> 403 ACCOUNT_PENDING_APPROVAL -> PendingScreen
Admin web -> :approve(date) -> ACTIVE + UserChanged -> member "Check again" -> Ready
```

## File Changes

| Area | Files |
|------|-------|
| DB | Create `backend/src/main/resources/db/migration/V18__member_self_registration.sql`. It widens the status CHECK constraint, adds `origin`, `approved_at` and `app_user_self_approved`, adds `gym.member_self_registration`, and adds a partial index on `app_user(gym_id) where status='AWAITING_APPROVAL'`. |
| Domain | Modify `identity/domain/AppUser.kt` (statuses, `UserOrigin`, origin field) and `identity/domain/AccessGuard.kt` (2 new denials). |
| Application | Modify `ProvisionUserUseCase.kt` (D4, D7, D10), `AppUserRepository.kt` + `JdbcAppUserRepository.kt` (D2; new methods `approve`, `countOpenSelfRegistrations`, `findExpiredRegistrationIds`), `UserLifecycleUseCase.kt` (D13), `PasswordChangeLimiter.kt` (now delegates to the extracted limiter) and `GymBrandingReader.kt` + `JdbcGymBrandingReader.kt`. Create `RegisterMemberUseCase.kt`, `RegistrationLimiter.kt`, `FixedWindowLimiter.kt`, `ApproveRegistrationUseCase.kt` and `PurgeRegistrationsUseCase.kt`. |
| Adapters | Create `adapter/in/web/RegistrationController.kt`, `adapter/in/security/RegistrationSecurityConfig.kt` and `adapter/in/scheduling/RegistrationPurgeJob.kt`. Modify `UserAdminController.kt` (`:approve`, `:reject`), `AccountBodyLimitFilter.kt`, `AccountProblems.kt` and `ProblemResponses.kt`. |
| Tenancy | Modify `JdbcGymRepository.kt`, the gym domain, the update use case and the controller (flag). |
| Contract | Modify `contracts/openapi/openapi.yaml`, see below. |
| Web | Modify `UsersPage.tsx` (status filter, pending-first option), `AdminHome.tsx` (badge), `UserDetailPage.tsx` and `SettingsPage.tsx`. Create `users/ApproveRegistrationButton.tsx`, `users/RejectRegistrationButton.tsx` and `SelfRegistrationSection.tsx`. Update `i18n/{en,es,pt-BR}.json` and regenerate the orval client. |
| Android | Modify `core/network/.../SessionEvent.kt` (`BlockReason.PENDING_APPROVAL`, `REJECTED`), `SessionInterceptor.kt`, `core/auth/SessionManager.kt` (new `recheck()` that calls `events.reset()` and then reloads) and `ui/Screens.kt`. Create `ui/RegisterScreen` and `RegisterViewModel.kt`, plus a `RegistrationRepository` in `core/auth`. Add strings in the 3 `values*` directories. |

## Interfaces / Contracts

- `POST /registrations`: `security: []`, `Idempotency-Key` header required (pattern reused). Request body: `RegistrationRequest {gymCode ^[a-z0-9]{3,20}$, username (USERNAME_FORMAT), displayName, password (writeOnly, 8..128)}`. Responses:

  | Status | Meaning |
  |--------|---------|
  | 201 / 200 | `Registration {userId, status}` |
  | 400 | Validation failed |
  | 404 | `REGISTRATION_UNAVAILABLE` |
  | 409 | `USERNAME_TAKEN`, `IDEMPOTENCY_KEY_REUSED` or `REGISTRATION_QUEUE_FULL` |
  | 422 | `PASSWORD_REJECTED` or `USERNAME_REJECTED` |
  | 429 | Rate limited, with `Retry-After` |
  | 503 | Service unavailable |

- `POST /users/{id}:approve` takes `ApproveRegistrationRequest {membershipValidUntil: date}` and returns `UserDetail`. `POST /users/{id}:reject` returns `UserDetail`.
- Enum and schema changes:
  - `UserStatus` gains `AWAITING_APPROVAL` and `REJECTED`.
  - `BlockedProblem` gains `ACCOUNT_PENDING_APPROVAL` and `ACCOUNT_REJECTED`.
  - New problem schemas `RegistrationUnavailableProblem` and `RegistrationLimitProblem`, following the existing own-enum pattern so that `ErrorCode` stays closed.
  - `Gym` and `UpdateOwnGymRequest` gain `memberSelfRegistration`.
- Android compatibility:
  - Older builds that receive the new 403 codes get no session event, so `me()` fails and they land on LoadFailed (retry). That degrades the screen but nothing crashes.
  - The kotlinx enums throw on unknown values. Android only receives `UserStatus` through trainer lists, which are filtered to `status='ACTIVE'` (`JdbcAppUserRepository.kt:63`), so the new values never reach older builds. A test pins that filter.

## Testing Strategy

| Layer | What | Approach |
|-------|------|----------|
| Unit | AccessGuard denials, the limiter windows, the fingerprint excluding the password, `toString` redaction | Existing JUnit style; Caffeine `Ticker` fake |
| Integration (Testcontainers) | **A SELF row stuck in PENDING/FAILED is reconciled to AWAITING_APPROVAL, never ACTIVE.** Also: the CHECK constraint rejects a direct `ACTIVE` update; replay and resume; the cap; the uniform 404 across all 4 causes; RLS isolation with `TwoGymSeeder`; the approve/reject version fence and cache eviction; purge; delete of REJECTED and AWAITING | `ProvisionUser*Test` and `UserLifecycleEndpointsTest` patterns, fake `IdentityProvider` |
| Security | `/registrations` ignores invalid bearer tokens; every other path stays authenticated; no password in captured logs | `SecurityChainTest` and an OutputCapture assertion |
| Web | Badge count, approve dialog prefilled with +1 month, reject confirmation, settings toggle, i18n parity | Vitest + `i18n.test.ts` |
| Android | Interceptor mapping, `recheck()` reset, RegisterViewModel errors and idempotency key reuse, `StringParityTest` | JUnit + Turbine |

## Migration / Rollout (feature-branch-chain)

| Slice | Content | Est. lines |
|-------|---------|------------|
| 1 | V18, domain statuses and origin, AccessGuard, `activate` CASE, the exhaustive `when` updates, reconciler safety test, OpenAPI enums | ~350 |
| 2 | Saga generalization (D4, D7, D10), RegisterMemberUseCase, gym reader | ~380 |
| 3 | Registration chain, controller, limiter, body limit, `/registrations` contract | ~380 |
| 4 | Approve, reject, delete changes, purge job, contract | ~380 |
| 5 | Tenancy flag, settings toggle, web queue, badge, dialogs, web i18n | ~400 |
| 6 | Android register, pending and rejected screens, `recheck`, strings | ~400 |

Each slice is safe on its own: the flag defaults to false, so the endpoint merged in slice 3 exposes nothing until slice 5 ships the toggle. Rollback: switch the flag off, then revert slices in reverse order. Before narrowing the CHECK constraint, purge the SELF rows.

## Open Questions

- [ ] Confirm the HTTP status for the uniform refusal (404 here). No design element depends on it.
