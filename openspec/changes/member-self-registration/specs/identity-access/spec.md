# Identity and Access Delta Specification

Delta relative to `openspec/changes/gym-saas-mvp/specs/identity-access/spec.md`.

## ADDED Requirements

### Requirement: Pending and rejected account denial

A user with local status `AWAITING_APPROVAL` MUST be refused on every request with 403 `ACCOUNT_PENDING_APPROVAL`. A user with status `REJECTED` MUST be refused on every request with 403 `ACCOUNT_REJECTED`. Both denials MUST be decided from the local database, independent of token validity, and MUST NOT depend on any Clerk state. When the gym is also INACTIVE or expired, the gym denial (`GYM_INACTIVE` / `GYM_EXPIRED`) MUST take precedence. The only way out of `AWAITING_APPROVAL` is an approval or rejection by a GYM_ADMIN. Self-registration MUST NOT introduce any path to an ACTIVE status without approval, and `PENDING` (provisioning in flight) MUST remain distinct from `AWAITING_APPROVAL`.

#### Scenario: Pending user denied
- GIVEN member `ana` is `AWAITING_APPROVAL` and holds a valid token
- WHEN she calls any API, including read-own-profile
- THEN the response is 403 `ACCOUNT_PENDING_APPROVAL`

#### Scenario: Rejected user denied
- GIVEN member `ana` is REJECTED
- WHEN she calls any API
- THEN the response is 403 `ACCOUNT_REJECTED`

#### Scenario: Approval takes effect immediately
- GIVEN `ana` was denied as pending and the GYM_ADMIN approves her
- WHEN she calls an API again
- THEN the cached denial is not applied and the call is evaluated as an ACTIVE member

#### Scenario: Gym block wins
- GIVEN `ana` is `AWAITING_APPROVAL` and her gym is INACTIVE
- WHEN she calls any API
- THEN the response is 403 `GYM_INACTIVE`

#### Scenario: Provisioning in flight is not pending approval
- GIVEN an admin-created user is in `PENDING`
- WHEN the user calls any API
- THEN the response is the existing plain 403, not `ACCOUNT_PENDING_APPROVAL`

#### Scenario: Pending user cannot read others
- GIVEN `ana` is `AWAITING_APPROVAL`
- WHEN she requests any program, member or gym data
- THEN no data is returned

### Requirement: Public registration route is the only anonymous route

`POST /registrations` MUST be the only business endpoint reachable without a token; every other route except health MUST keep requiring authentication. The public route MUST NOT read tenant, role or user from client-controlled input beyond the gym code used to resolve the gym.

#### Scenario: Other routes still protected
- WHEN an unauthenticated request calls any route other than `POST /registrations` and health
- THEN the response is 401

#### Scenario: Registration without token
- WHEN an unauthenticated caller posts a valid registration
- THEN no 401 is returned for lack of a token

## MODIFIED Requirements

### Requirement: Deactivated users

A user with `active = false` MUST be rejected on every request with 403. Users in status `AWAITING_APPROVAL` and `REJECTED` MUST likewise be rejected on every request, with the distinct codes defined in "Pending and rejected account denial".

(Previously: only deactivated users were listed.)

#### Scenario: Deactivated trainer
- GIVEN trainer T is deactivated by the GYM_ADMIN
- WHEN T calls any API
- THEN the response is 403
- AND T's assigned members become unassigned and their programs are kept (assumption A3)

## Assumptions

- A1: The wire codes `ACCOUNT_PENDING_APPROVAL` and `ACCOUNT_REJECTED` are fixed here; the exact rejected code is a design confirmation.
- A2: Gym denials take precedence over pending/rejected denials so a blocked gym is shown consistently.
