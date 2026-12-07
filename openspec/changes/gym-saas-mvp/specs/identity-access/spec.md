# Identity and Access Specification

Clerk-based authentication, local user mapping, roles, tenant isolation and expiry enforcement. The local database is the source of truth for role and `gym_id`. Clerk Organizations are not used.

## ADDED Requirements

### Requirement: Login with gym code and username

Users MUST sign in by providing gym code, username and password. Clients MUST compose the Clerk identifier as `{gymCode}_{username}` (lowercase). SUPERADMIN signs in with a reserved identifier that does not use a gym code (assumption A1). The role toggle seen in prototypes MUST NOT exist; role comes from the account.

#### Scenario: Successful login
- GIVEN member `ana` exists in gym `fitcentral`
- WHEN she signs in with gym code `fitcentral`, username `ana` and the correct password
- THEN Clerk authenticates `fitcentral_ana`
- AND the backend maps the token to the local user and role MEMBER

#### Scenario: Wrong gym code
- WHEN a user signs in with gym code `other` and username `ana`
- THEN authentication fails with a generic invalid-credentials error
- AND the error does not reveal whether the gym or username exists

#### Scenario: Same username in different gyms
- GIVEN gyms `gymone` and `gymtwo` both have a user `carlos`
- WHEN each signs in with their own gym code
- THEN each authenticates as a distinct Clerk user (`gymone_carlos`, `gymtwo_carlos`)
- AND each maps to a local user in the correct gym

### Requirement: Local user mapping

Every authenticated request MUST be mapped from the verified Clerk `sub` to a local user (`clerk_user_id`). Role and `gym_id` MUST be read from the local database, never from client input or client-controlled claims. A valid Clerk token with no local user MUST be rejected with 403.

#### Scenario: Unmapped Clerk user
- GIVEN a Clerk user exists without a local user record
- WHEN it calls any API
- THEN the response is 403

#### Scenario: Forged tenant id
- GIVEN a member of gym A
- WHEN they send a request with a header or body field `gym_id` = gym B
- THEN the field is ignored and gym A scope applies

### Requirement: Token verification

The backend MUST verify the Clerk session JWT signature, expiry and issuer via JWKS. Requests with missing, expired or invalid tokens MUST be rejected with 401.

The token MUST also carry `exp`, `iat` and `sub`, MUST be signed with RS256, and MUST NOT belong to a Clerk session whose status is `pending`. When the `azp` claim is present it MUST be one of the configured allowed parties; an **absent `azp` is accepted** (Clerk omits it for some token types, and tokens minted from a JWT template share the signing key and issuer). `azp` is therefore not an authorisation gate: the gate is the `sub` -> local `app_user` lookup, and a valid token whose `sub` has no active local user MUST be refused. The `iss` claim MUST match the configured issuer exactly. A 401 carries a bare `WWW-Authenticate: Bearer` challenge without error details.

#### Scenario: Missing or tampered token
- WHEN a request has no bearer token or a modified signature
- THEN the response is 401

#### Scenario: Token without expiry or from a pending session
- WHEN a validly signed token has no `exp` or `iat`, or carries `sts` = `pending`
- THEN the response is 401

#### Scenario: Key set unavailable
- WHEN the Clerk key set cannot be fetched within the timeout, or the refetch for an unknown `kid` is refused while Clerk is backing off after a failure
- THEN the response is 503 with code `SERVICE_UNAVAILABLE` and a `Retry-After` header, the request does not hang, and a malformed or otherwise bad token is still 401
- AND an unknown `kid` whose refetch is merely throttled while Clerk is healthy is answered from the cached key set: no matching key, so 401, not 503

#### Scenario: Known keys survive a Clerk outage
- WHEN the key cache expires while Clerk is unreachable
- THEN tokens of already known keys keep validating from the last good key set (for up to one hour)

#### Scenario: Forged key ids cannot block a key rotation
- WHEN tokens with random `kid` values flood the API and Clerk publishes a new signing key
- THEN tokens of the new key validate within one refetch interval

### Requirement: Roles

There MUST be four roles: SUPERADMIN (no gym), GYM_ADMIN, TRAINER, MEMBER. A user MUST have exactly one role. Permission matrix:

| Capability | SUPERADMIN | GYM_ADMIN | TRAINER | MEMBER |
|------------|-----------|-----------|---------|--------|
| Manage gyms | yes | no | no | no |
| Manage gym users | no | own gym | no | no |
| Manage global exercises | yes | no | no | no |
| Manage custom exercises | no | own gym | no | no |
| Read member data | no | own gym | assigned members only | self |
| Assign programs | no | own gym | assigned members only | self-created only |
| Log workouts, body data | no | no | no | self |

SUPERADMIN MUST NOT read member training, body data or photos.

#### Scenario: Trainer reads assigned member
- GIVEN trainer T is assigned to member M in the same gym
- WHEN T requests M's progress
- THEN the data is returned

#### Scenario: Trainer reads non-assigned member
- GIVEN member N in the same gym is assigned to another trainer or none
- WHEN trainer T requests N's progress, programs, body data or photos
- THEN the response is 403 (or 404, consistently for all such cases)

#### Scenario: Member reads another member
- WHEN a member requests another member's data in the same gym
- THEN the response is 403/404

#### Scenario: Role escalation blocked
- WHEN a TRAINER calls a GYM_ADMIN endpoint (e.g. create user)
- THEN the response is 403

### Requirement: Tenant isolation

All tenant-scoped queries MUST be filtered by the authenticated user's `gym_id`. Tenant-scoped endpoints MUST NOT accept a tenant id from the client as authority. Access to a resource belonging to another gym MUST fail and MUST NOT reveal its existence (404 or 403, consistently).

#### Scenario: Cross-tenant read by id
- GIVEN gym A's program P and a user of gym B
- WHEN the user of gym B requests P by id
- THEN the response is 404/403 and no data from P is returned

#### Scenario: Cross-tenant write by id
- WHEN a GYM_ADMIN of gym B attempts to update or delete a user of gym A by id
- THEN the operation fails and gym A's user is unchanged

#### Scenario: List endpoints
- GIVEN gyms A and B each have 5 members
- WHEN a GYM_ADMIN of gym A lists members
- THEN exactly gym A's 5 members are returned

#### Scenario: Cross-tenant relation
- WHEN a GYM_ADMIN of gym A assigns a member of gym A to a trainer of gym B (by id)
- THEN the assignment is rejected

### Requirement: Gym status and expiry enforcement

On every request from a non-SUPERADMIN user, the backend MUST check that the gym is ACTIVE and not expired, independent of token validity. Blocked requests MUST return a distinct error code (e.g. 403 `GYM_INACTIVE` / `GYM_EXPIRED`) so clients can show the right screen. Already-issued tokens MUST NOT bypass the check.

#### Scenario: Inactive gym
- GIVEN gym A is INACTIVE and a member holds a still-valid token
- WHEN the member calls any API
- THEN the response is 403 `GYM_INACTIVE`

#### Scenario: Expired gym
- GIVEN gym A's `valid_until` is in the past (gym timezone)
- WHEN any user of gym A calls any API
- THEN the response is 403 `GYM_EXPIRED`

#### Scenario: Superadmin exempt
- WHEN a SUPERADMIN calls gym-management APIs
- THEN no gym status check applies

### Requirement: Member membership expiry (read-only)

When a member's `membership_valid_until` is in the past (gym timezone), the member MUST be able to authenticate and read their own data but MUST NOT perform writes (log workouts, create programs, upload photos, edit body data). Write attempts MUST return 403 `MEMBERSHIP_EXPIRED`. Responses MUST carry enough information for clients to show a renewal banner.

#### Scenario: Expired member reads
- GIVEN member M with `membership_valid_until` yesterday
- WHEN M requests their active program and progress
- THEN data is returned with an expired-membership indicator

#### Scenario: Expired member writes
- WHEN M tries to log a workout
- THEN the response is 403 `MEMBERSHIP_EXPIRED` and nothing is stored

#### Scenario: Renewal restores writes
- GIVEN the GYM_ADMIN extends M's validity
- WHEN M logs a workout
- THEN the write succeeds

#### Scenario: Trainers and admins not affected
- GIVEN a member is expired
- WHEN their trainer assigns a program to them
- THEN the assignment succeeds (assumption A2)

### Requirement: Deactivated users

A user with `active = false` MUST be rejected on every request with 403.

#### Scenario: Deactivated trainer
- GIVEN trainer T is deactivated by the GYM_ADMIN
- WHEN T calls any API
- THEN the response is 403
- AND T's assigned members become unassigned and their programs are kept (assumption A3)

## Assumptions

- A1: SUPERADMIN uses a reserved Clerk identifier (e.g. username `superadmin` without gym prefix); gym codes MUST NOT equal reserved words. Exact scheme is a design decision.
- A2: Trainer/admin actions on an expired member are allowed; only the member's own writes are blocked.
- A3: Trainer deactivation unassigns members (explore Q13, open).
- A4: Clerk username character set and length constraints (min length, allowed characters) MUST be verified at design time; gym code and username are constrained to a safe subset of it. Verified on a Clerk dev instance: dots are refused (`form_username_invalid_character`), so the username is limited to lowercase letters, digits and `-`; `_` stays reserved as the separator.
- A5: Wrong role/tenant returns 404 vs 403 is a design choice, but MUST be consistent within an endpoint.
