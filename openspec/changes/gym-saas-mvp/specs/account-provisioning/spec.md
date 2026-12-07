# Account Provisioning Specification

Backend-driven creation of Clerk users and local users, generated passwords, resets and forced password change. No email is required from end users.

## ADDED Requirements

### Requirement: Who creates whom

SUPERADMIN MUST create GYM_ADMIN accounts (during gym creation or afterwards). GYM_ADMIN MUST create TRAINER and MEMBER accounts in their own gym. No other role MAY create accounts. Member self-signup MUST NOT exist.

#### Scenario: Admin creates member
- GIVEN a GYM_ADMIN of gym `fitcentral`
- WHEN they create member `ana` with a display name
- THEN a Clerk user `fitcentral_ana` and a local MEMBER user in that gym are created
- AND `must_change_password = true`

#### Scenario: Admin created before the gym is activated
- GIVEN a gym that is INACTIVE (set up but not yet activated)
- WHEN the SUPERADMIN creates its GYM_ADMIN
- THEN the account is created (intended: the gym is prepared before activation; the admin stays blocked with `GYM_INACTIVE` until the gym is activated)

#### Scenario: Trainer cannot create accounts
- WHEN a TRAINER calls the create-user endpoint
- THEN the response is 403

#### Scenario: Admin cannot create admin or superadmin
- WHEN a GYM_ADMIN requests role GYM_ADMIN or SUPERADMIN
- THEN the request is rejected with 403/validation error

### Requirement: Username uniqueness

Usernames MUST be unique within a gym (case-insensitive). The same username MAY exist in different gyms because Clerk stores `{gymCode}_{username}`. Usernames MUST NOT be reusable across gyms to infer identity. The backend MUST reject a username whose composed Clerk identifier would conflict, and MUST NOT leave partial state (see atomicity).

#### Scenario: Duplicate within gym
- GIVEN `fitcentral` has user `ana`
- WHEN its GYM_ADMIN creates another user `Ana`
- THEN the request is rejected with a conflict error

#### Scenario: Same username in another gym
- GIVEN `fitcentral` has user `ana`
- WHEN the GYM_ADMIN of `otherfit` creates `ana`
- THEN it succeeds and Clerk holds both `fitcentral_ana` and `otherfit_ana`

#### Scenario: Invalid username
- WHEN a username contains spaces, `@`, a dot, an underscore, or characters outside the allowed set (lowercase letters, digits and hyphen), starts or ends with a hyphen, or is outside the length bounds (3 to 30)
- THEN the request is rejected with a validation error

#### Scenario: Username refused by Clerk
- GIVEN a username that passes our format but that Clerk refuses (`form_username_*`)
- WHEN the account is provisioned
- THEN the request is rejected with `422` `USERNAME_REJECTED`, nothing is left behind and Clerk is not asked again

### Requirement: Generated password

The backend MUST generate the initial password with a cryptographically secure RNG. The password MUST be at least 12 characters (exceeding Clerk's minimum of 8), include mixed character classes, and MUST be accepted by Clerk (not breached). If Clerk rejects the generated password, the backend MUST regenerate and retry (bounded, e.g. 3 attempts) before failing the request. The plain password MUST be returned exactly once in the creation/reset response, MUST NOT be persisted locally, and MUST NOT appear in logs, analytics, or later API responses.

#### Scenario: Password shown once
- WHEN a member is created
- THEN the response contains the plain password
- AND a subsequent GET of the user does not contain it
- AND no log or event contains it

#### Scenario: Breached password retried
- GIVEN Clerk rejects the first generated password as breached
- WHEN the backend retries
- THEN a new password is generated and the account is created with it

#### Scenario: Retries exhausted
- GIVEN Clerk rejects all attempts
- WHEN the limit is reached
- THEN the request fails with a retryable error
- AND no local user and no Clerk user remain

### Requirement: Atomic provisioning

Creating a user MUST NOT leave an orphan Clerk user or an orphan local user. If the local insert fails after Clerk creation, the backend MUST delete the Clerk user (compensation). If Clerk creation fails, no local record MUST be persisted.

#### Scenario: Local failure compensated
- GIVEN Clerk created the user but the local insert fails
- THEN the Clerk user is removed and the caller receives an error

#### Scenario: Clerk outage
- GIVEN the Clerk API is unavailable
- WHEN an admin creates a member
- THEN the request fails and no local user exists

### Requirement: Password regeneration

A GYM_ADMIN MUST be able to regenerate the password of TRAINER and MEMBER users in their own gym. A SUPERADMIN MUST be able to regenerate the password of any GYM_ADMIN. Regeneration MUST set `must_change_password = true`, invalidate the previous password, and show the new password once. Regeneration across gyms MUST be impossible.

#### Scenario: Admin resets member
- GIVEN member `ana` in gym A
- WHEN the GYM_ADMIN of gym A regenerates her password
- THEN a new password is shown once and the old one stops working
- AND every active session of the user is signed out, in the same identity provider call that sets the password
- AND `must_change_password = true`

#### Scenario: Cross-gym reset blocked
- WHEN the GYM_ADMIN of gym B attempts to regenerate a password for a user of gym A
- THEN the operation fails and the user is unchanged

#### Scenario: Admin cannot reset admin
- WHEN a GYM_ADMIN attempts to reset another GYM_ADMIN
- THEN the response is 403

### Requirement: Forced password change

While `must_change_password = true`, every API request except change-password and read-own-profile MUST be rejected with a distinct error (e.g. 403 `PASSWORD_CHANGE_REQUIRED`). The caller MUST send their current password, which MUST be verified before the password is changed. After a successful change the flag MUST be cleared and every active session of the user MUST be signed out (in the same identity provider call that sets the password). The new password MUST satisfy Clerk constraints (min 8, not breached); both passwords are limited to 128 characters and the request body to 4 KB.

#### Scenario: First login
- GIVEN a newly created member with `must_change_password = true`
- WHEN they log in and request their program
- THEN the response is 403 `PASSWORD_CHANGE_REQUIRED`
- AND clients route to the change-password screen

#### Scenario: Change succeeds
- WHEN the member sends the correct current password and a compliant new password
- THEN the flag is cleared, all sessions are signed out and the member signs in again with the new password

#### Scenario: Wrong current password
- WHEN the member sends a current password that does not match
- THEN the change is rejected with 422 `CURRENT_PASSWORD_INVALID`, nothing changes and the flag remains set

#### Scenario: Change races an admin reset
- GIVEN an administrator resets the member's password while the member's own change is in flight
- THEN `must_change_password` stays set and the member's request fails with 409 `CONFLICT`, so the member changes the password again

#### Scenario: Weak or breached new password
- WHEN the member submits a password below 8 chars or known breached
- THEN the change is rejected with the reason and the flag remains set

### Requirement: Deactivate and delete users

A GYM_ADMIN MUST be able to deactivate a user (blocks login, keeps data) and delete a member (removes data per `body-tracking` deletion rule). Deleting or deactivating a user MUST also disable or delete the Clerk user so credentials stop working.

#### Scenario: Deactivate member
- WHEN the GYM_ADMIN deactivates member M
- THEN M cannot access the API and the Clerk session is no longer usable for it

#### Scenario: Delete member
- WHEN the GYM_ADMIN deletes member M
- THEN the local user, owned data, media objects and Clerk user are removed

### Requirement: Member assignment and validity

A GYM_ADMIN MUST be able to assign a member to at most one trainer of the same gym, change or clear the assignment, and set `membership_valid_until`.

#### Scenario: Assign trainer
- WHEN the GYM_ADMIN assigns member M to trainer T of the same gym
- THEN T can access M under `identity-access` rules

#### Scenario: Reassign
- GIVEN M is assigned to T1
- WHEN the admin assigns M to T2
- THEN T1 loses access and T2 gains it

#### Scenario: Cross-gym trainer rejected
- WHEN the admin assigns M to a trainer of another gym
- THEN the request is rejected

## Assumptions

- A1: Password length 12 chosen for generator; Clerk minimum (8) and breach check are the binding constraints.
- A2: Retry count is 3 (design may tune).
- A3: Plain password is delivered over the API response only; no email/SMS in MVP.
- A4: Optional member fields (plan name, phone, member id) MAY be stored but are not required.
