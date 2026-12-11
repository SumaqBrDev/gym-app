# Member Self-Registration Specification

A MEMBER requests an account from the Android app with a gym code, username, display name and own password. The account stays locked (`AWAITING_APPROVAL`) until the GYM_ADMIN approves it. This is a new capability; there is no baseline.

## ADDED Requirements

### Requirement: Public registration request

The system MUST expose a public, unauthenticated `POST /registrations` that accepts `gymCode`, `username`, `displayName` and `password`, and an `Idempotency-Key` header. A successful request MUST create a Clerk user `{gymCode}_{username}` with the member's own password and a local MEMBER user with status `AWAITING_APPROVAL`, `must_change_password = false`, and a placeholder membership date. The response MUST report status `AWAITING_APPROVAL`, MUST carry `Cache-Control: no-store`, and MUST NOT echo the password. Only the MEMBER role MAY self-register; TRAINER and GYM_ADMIN accounts MUST remain admin-created. Username format and uniqueness rules of `account-provisioning` apply. A Clerk password rejection (too short, breached) MUST be returned to the caller as 422 `PASSWORD_REJECTED` with no regeneration, and nothing is left behind.

#### Scenario: Successful registration
- GIVEN gym `fitcentral` has self-registration enabled and is ACTIVE
- WHEN a caller posts gymCode `fitcentral`, username `ana`, a display name and a compliant password
- THEN a Clerk user `fitcentral_ana` and a local MEMBER user with status `AWAITING_APPROVAL` exist
- AND `must_change_password = false`
- AND the response is `AWAITING_APPROVAL` with `Cache-Control: no-store` and no password

#### Scenario: Role cannot be chosen
- WHEN the body contains a `role` field set to TRAINER or GYM_ADMIN
- THEN the field is ignored or the request is rejected, and only a MEMBER can result

#### Scenario: Password rejected by Clerk
- GIVEN Clerk refuses the chosen password as breached or too weak
- WHEN the registration is submitted
- THEN the response is 422 `PASSWORD_REJECTED`, no password is regenerated, and no local user or Clerk user remains

#### Scenario: Username already taken
- GIVEN `fitcentral` already has a user `ana` in any status (including REJECTED)
- WHEN a caller registers `Ana` in `fitcentral`
- THEN the response is a conflict error and nothing is created

#### Scenario: Invalid username
- WHEN the username violates the format of `account-provisioning`
- THEN the request is rejected with a validation error

### Requirement: Uniform registration refusal

When the gym code is unknown, the gym has self-registration disabled, or the gym is INACTIVE, blocked or expired, the system MUST respond with the same refusal `REGISTRATION_UNAVAILABLE` (same status, code and body shape), so a caller cannot distinguish these cases or infer whether a gym exists. Refusal MUST be decided before any Clerk call.

#### Scenario: Unknown gym code
- WHEN a caller registers against a gym code that does not exist
- THEN the response is `REGISTRATION_UNAVAILABLE`

#### Scenario: Flag off
- GIVEN gym `fitcentral` exists with self-registration disabled
- WHEN a caller registers against it
- THEN the response is identical to the unknown-gym response

#### Scenario: Inactive or expired gym
- GIVEN gym `fitcentral` has self-registration enabled but is INACTIVE or expired
- WHEN a caller registers against it
- THEN the response is identical to the unknown-gym response and no Clerk call is made

### Requirement: Registration abuse controls

The system MUST apply in-memory rate limits to the public endpoint at least per gym code and per (gym code, username), and MUST cap `AWAITING_APPROVAL` requests per gym at 50. Requests above a limit MUST be refused with 429 and a `Retry-After` header; a full queue MUST be refused with a distinct closed code. The request body MUST be size-limited (4 KB). Limits are per instance and reset on restart (accepted for v1, documented). No client-IP limit is required while the proxy forwarding is not trusted.

#### Scenario: Rate limit exceeded
- WHEN the per-gym or per-(gym, username) request limit is exceeded within its window
- THEN the response is 429 with `Retry-After` and no Clerk call is made

#### Scenario: Pending cap reached
- GIVEN gym `fitcentral` has 50 `AWAITING_APPROVAL` users
- WHEN another valid registration arrives
- THEN it is refused with the closed code and nothing is created

#### Scenario: Cap frees up
- GIVEN the gym is at 50 pending
- WHEN the admin approves, rejects or deletes one request, or one is purged
- THEN a new registration is accepted (REJECTED rows do not count toward the cap)

#### Scenario: Oversized body
- WHEN the body exceeds 4 KB
- THEN it is rejected before processing

### Requirement: Registration idempotency

`POST /registrations` MUST support `Idempotency-Key`. The request fingerprint MUST exclude the password. A replay with the same key and the same non-secret fields MUST return 200 with the original outcome and MUST NOT require the password again. A replay with the same key and different non-secret fields MUST be rejected with a conflict.

#### Scenario: Lost response retried
- GIVEN a registration succeeded but the response was lost
- WHEN the client retries with the same Idempotency-Key and without the password
- THEN the response is 200 with status `AWAITING_APPROVAL` and no second user is created

#### Scenario: Key reused with different fields
- WHEN the same key is sent with a different username
- THEN the request is rejected with a conflict and nothing is created

### Requirement: Password handling

The member's password MUST only transit the request body to the identity provider. It MUST NOT be persisted locally, MUST NOT appear in logs, analytics, events, idempotency records, error responses or `toString` output, and MUST NOT be returned by any later API call.

#### Scenario: Password never stored or logged
- WHEN a registration succeeds or fails
- THEN no database row, idempotency record, log line, event or response contains the password

### Requirement: Crashed registration never becomes active

A self-registered row MUST record its origin or target status. Every recovery path (reconciler, `resume`, retry, compensation) MUST settle a self-registered row to `AWAITING_APPROVAL` at most, and MUST NEVER set it to ACTIVE. `PENDING` MUST remain "provisioning in flight" and MUST NOT be reused for "awaiting approval". Only an explicit GYM_ADMIN approval MAY make the user ACTIVE.

#### Scenario: Crash after Clerk user creation
- GIVEN a self-registration created the Clerk user and then the process crashed before the local status settled
- WHEN the reconciler recovers the row
- THEN the user ends `AWAITING_APPROVAL` (or is removed with its Clerk user), never ACTIVE

#### Scenario: Resume of a stuck self-registration
- GIVEN a self-registered row stuck in `PENDING` past the stale threshold
- WHEN `resume` or the reconciler runs
- THEN the row never reaches ACTIVE without an approval action, and the user cannot access the API

#### Scenario: Admin-created user unaffected
- GIVEN an admin-created user stuck in `PENDING`
- WHEN the reconciler recovers it
- THEN it settles to ACTIVE as before this change

#### Scenario: Failed self-registration compensated
- GIVEN the local insert or settle fails after Clerk creation
- THEN the Clerk user is removed and no local row remains

### Requirement: Approve and reject

A GYM_ADMIN MUST be able to approve or reject `AWAITING_APPROVAL` members of their own gym with `POST /users/{id}:approve` and `POST /users/{id}:reject`. Approve MUST require `membershipValidUntil` (a date), set the member's `membership_valid_until`, set status ACTIVE and make no identity-provider call. Reject MUST set status REJECTED. Both MUST be version-fenced, MUST invalidate the cached principal, and MUST be idempotent when the user is already in the target state. TRAINER, MEMBER and SUPERADMIN MUST get 403; a user of another gym MUST NOT be affected. Approving or rejecting a user not in a valid source state MUST be refused with a conflict.

#### Scenario: Approve with expiry
- GIVEN member `ana` is `AWAITING_APPROVAL`
- WHEN the GYM_ADMIN approves with `membershipValidUntil` 2027-01-31
- THEN `ana` is ACTIVE with that expiry and her next API call succeeds

#### Scenario: Approve without expiry
- WHEN the GYM_ADMIN approves without `membershipValidUntil`
- THEN the request is rejected with a validation error and the user stays `AWAITING_APPROVAL`

#### Scenario: Reject
- WHEN the GYM_ADMIN rejects `ana`
- THEN her status is REJECTED and her next API call is denied with the rejected code

#### Scenario: Approve is idempotent
- GIVEN `ana` is already ACTIVE through approval
- WHEN the approve call is repeated
- THEN the response is successful and nothing changes

#### Scenario: Non-admin or cross-gym
- WHEN a TRAINER, or a GYM_ADMIN of another gym, calls approve or reject
- THEN the response is 403 (or 404 for another gym) and the user is unchanged

#### Scenario: Wrong source state
- GIVEN user `bob` is ACTIVE and was never pending
- WHEN the admin calls reject on `bob`
- THEN the request is refused with a conflict and `bob` is unchanged

### Requirement: Rejected requests reserve the username

A REJECTED user MUST be kept and MUST continue to reserve its username in the gym. The username becomes reusable only after the GYM_ADMIN deletes the REJECTED row (see `account-provisioning`). There is no re-apply flow in v1.

#### Scenario: Username stays reserved
- GIVEN `ana` was rejected
- WHEN anyone registers `ana` in the same gym again
- THEN the response is a username conflict

#### Scenario: Deleting frees the username
- GIVEN `ana` is REJECTED
- WHEN the GYM_ADMIN deletes her
- THEN the local row and Clerk user are removed and `ana` can register again

### Requirement: Pending request purge

Requests still `AWAITING_APPROVAL` after 14 days MUST be purged automatically: the local row and the Clerk user MUST both be removed, and the username freed. REJECTED rows MUST NOT be purged automatically. The purge MUST be idempotent and MUST tolerate a Clerk user that is already gone.

#### Scenario: Stale request purged
- GIVEN a request pending for 15 days
- WHEN the purge runs
- THEN the local user and the Clerk user are removed

#### Scenario: Recent request kept
- GIVEN a request pending for 13 days
- WHEN the purge runs
- THEN it is untouched

#### Scenario: Rejected not purged
- GIVEN a REJECTED row older than 14 days
- WHEN the purge runs
- THEN it is kept

#### Scenario: Clerk user already missing
- GIVEN the Clerk user of an expired request no longer exists
- WHEN the purge runs
- THEN the local row is still removed and the run does not fail

### Requirement: Member experience after registering

After a successful registration the Android app MUST sign the member in automatically and show a pending-approval screen with "Check again" and sign out. A REJECTED member MUST see a declined screen with sign out and no retry path. "Check again" MUST re-evaluate access and, once approved, lead to the normal app flow without requiring sign-out. Pending and rejected users MUST NOT be identified in analytics and no gym code, username or display name is sent. Android MUST handle the new status and denial codes without crashing older or unknown enum values. All new texts MUST exist in en, es and pt-BR.

#### Scenario: Register then wait
- WHEN registration succeeds
- THEN the member is signed in and sees the pending screen

#### Scenario: Check again after approval
- GIVEN the member sits on the pending screen and the admin approves
- WHEN the member taps "Check again"
- THEN the app proceeds to the normal flow

#### Scenario: Check again still pending
- WHEN the member taps "Check again" before approval
- THEN the pending screen remains

#### Scenario: Rejected member
- GIVEN the member was rejected
- THEN the declined screen is shown with sign out only

#### Scenario: Registration refused
- WHEN the app receives `REGISTRATION_UNAVAILABLE`
- THEN it shows a generic "registration is not available" message that does not reveal the cause

### Requirement: Admin pending queue

The web admin panel MUST list pending requests (users with status `AWAITING_APPROVAL`, MEMBER role) in the existing users list via the status filter, show a badge with the pending count, and provide approve (date required, prefilled with today plus one month) and reject (confirmation) actions. Status labels and error messages MUST exist in en, es and pt-BR. No email or push notification is sent in v1.

#### Scenario: Badge shows count
- GIVEN 3 pending requests
- THEN the admin panel shows a badge of 3

#### Scenario: Approve dialog
- WHEN the admin opens approve for a pending member
- THEN the date field is prefilled with today plus one month and must be confirmed to submit

## Assumptions

- A1: Rate limit values (per gym and per username windows) are a design decision; only the existence and 429 behaviour are specified.
- A2: Closed (cap) refusal status is a design decision; it MUST differ from `REGISTRATION_UNAVAILABLE`.
- A3: The placeholder membership date at request time carries no meaning until approval overwrites it.
- A4: A gym that becomes blocked after a request still denies the pending user per `identity-access` gym checks.
