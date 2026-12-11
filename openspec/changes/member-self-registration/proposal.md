# Proposal: Member Self-Registration with Admin Approval

## Intent

Members cannot join a gym from the app today: only a GYM_ADMIN can create accounts, so a new member trying the app gets "gym code, username or password incorrect". This change lets a MEMBER request an account from Android with the gym code and their own password. The account stays locked until the GYM_ADMIN approves it.

## Scope

### In Scope
- Public `POST /registrations`. It creates the Clerk user at request time with the member's password, which is never stored or logged. The local status is `AWAITING_APPROVAL`.
- New local statuses `AWAITING_APPROVAL` and `REJECTED`. AccessGuard returns 403 codes for them (`ACCOUNT_PENDING_APPROVAL`, rejected code).
- `POST /users/{id}:approve` (sets `membershipValidUntil`) and `POST /users/{id}:reject`. Only a GYM_ADMIN can call them.
- Abuse controls: a per-gym opt-in flag, a uniform `REGISTRATION_UNAVAILABLE` response, in-memory rate limits, a cap on pending requests and a 14-day purge.
- Web: a pending queue with a badge, approve and reject dialogs, and a Settings toggle.
- Android: a Register screen, plus pending and rejected screens with "Check again".
- OpenAPI contract, regenerated clients, and i18n in en, es and pt-BR.

### Out of Scope
- Email and push notifications, and a re-apply flow after rejection.
- Self-registration for TRAINER and GYM_ADMIN accounts.
- Distributed rate limiting and a trusted client IP (forward-headers).
- Clerk ban as defence-in-depth.

## Assumptions adopted (automatic mode, user may correct)

| # | Decision |
|---|----------|
| 1 | Per-gym opt-in `member_self_registration`. It is off by default and the GYM_ADMIN toggles it in Settings. |
| 2 | The admin enters `membershipValidUntil` at approval. The field is prefilled with today + 1 month. |
| 3 | A REJECTED request is kept and reserves the username. The admin can delete it. |
| 4 | Requests still pending after 14 days are purged, including the local row and the Clerk user. |
| 5 | At most 50 pending requests per gym. |
| 6 | Only a GYM_ADMIN approves, and only MEMBER accounts can self-register. |
| 7 | No notifications in v1. The admin sees a badge in the panel. |
| 8 | The member is signed in automatically after registering. |
| 9 | `mustChangePassword = false`. |
| 10 | Unknown code, flag off and blocked or expired gym all return the same `REGISTRATION_UNAVAILABLE`. |
| 11 | Idempotency-Key replay returns 200 and does not require the password again. |

## Capabilities

### New Capabilities
- `member-self-registration`: the public request, abuse controls, the approve and reject lifecycle, the purge, and what the member sees while waiting.

### Modified Capabilities
- `account-provisioning`: replace "Member self-signup MUST NOT exist" in "Who creates whom", and let an admin delete REJECTED rows.
- `identity-access`: add gate denials for AWAITING_APPROVAL and REJECTED.
- `tenant-management`: let the gym admin edit the self-registration setting.

## Approach

Exploration Approach A. Generalize the local-first provisioning saga so that the caller supplies the password and the saga has a target status. Approval only changes local state and makes no Clerk call. `PENDING` is NOT reused, because the reconciler treats it as stale.

## Affected Areas

| Area | Impact |
|------|--------|
| `backend/.../identity` (domain, AccessGuard, use cases, controllers, SecurityConfig, reconciler) | Modified/New |
| `backend/.../db/migration/V18__*` | New |
| `contracts/openapi/openapi.yaml` | Modified |
| `web/src/features/admin/users`, Settings, i18n | Modified |
| `android` auth, ui, i18n | Modified/New |

## Risks

| Risk | Likelihood | Mitigation |
|------|------------|------------|
| **Security-critical**: the reconciler or `resume` promotes a crashed self-registration to ACTIVE and skips approval | Med | Record the origin or target status on the row. A dedicated test checks that it is never promoted to ACTIVE. |
| Spam fills Clerk with users (MAU, rate limits) | Med | Opt-in flag, cap, purge, rate limits |
| The in-memory limiters fail open on restart and work on a single instance only | Med | Accepted for v1 and documented |
| The password leaks through logs | Low | toString redaction, no-store, body size limit |
| New enum values break older Android builds | Med | Verify how the client handles unknown enum values |

## Rollback Plan

Turn the gym flag off to disable the feature at once. To roll back code, revert the slices in reverse order. V18 only adds things (a widened CHECK constraint and a boolean column). Before narrowing the CHECK, purge AWAITING_APPROVAL and REJECTED rows and their Clerk users.

## Delivery hint (non-binding)

Feature-branch chain:
1. DB, domain, gate and reconciler awareness
2. Public endpoint, abuse controls and OpenAPI
3. Approve and reject API, web queue and toggle
4. Android and i18n

## Success Criteria

- [ ] A member of an opted-in gym registers, signs in and sees a pending screen. Requests are refused generically for any gym that has not opted in.
- [ ] After approval the member gets normal access with the entered expiry. After rejection they see the declined screen.
- [ ] No path, including reconciler recovery, reaches ACTIVE without an admin approving.
- [ ] The password is never persisted or logged.
