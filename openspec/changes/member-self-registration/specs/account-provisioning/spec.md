# Account Provisioning Delta Specification

Delta relative to `openspec/changes/gym-saas-mvp/specs/account-provisioning/spec.md`. Self-registration itself is specified in `member-self-registration`.

## MODIFIED Requirements

### Requirement: Who creates whom

SUPERADMIN MUST create GYM_ADMIN accounts (during gym creation or afterwards). GYM_ADMIN MUST create TRAINER and MEMBER accounts in their own gym. A MEMBER MAY additionally request their own account through self-registration (see `member-self-registration`) only for a gym that opted in; such an account MUST stay locked until a GYM_ADMIN approves it. No other role MAY create accounts, and TRAINER, GYM_ADMIN and SUPERADMIN accounts MUST NOT be self-created.

(Previously: "Member self-signup MUST NOT exist.")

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

#### Scenario: Self-registration limited to members of opted-in gyms
- WHEN an unauthenticated caller registers for a gym that opted in
- THEN only a MEMBER account in `AWAITING_APPROVAL` can result
- AND no self-registration path can create a TRAINER, GYM_ADMIN or SUPERADMIN

#### Scenario: Self-signup without opt-in
- GIVEN a gym that has not enabled self-registration
- WHEN an unauthenticated caller attempts to register
- THEN no account is created

### Requirement: Deactivate and delete users

A GYM_ADMIN MUST be able to deactivate a user (blocks login, keeps data) and delete a member (removes data per `body-tracking` deletion rule). A GYM_ADMIN MUST also be able to delete a member in status `REJECTED` (and `AWAITING_APPROVAL`) to free its username. Deleting or deactivating a user MUST also disable or delete the Clerk user so credentials stop working.

(Previously: deletion was described for active members only; REJECTED rows were not addressed.)

#### Scenario: Deactivate member
- WHEN the GYM_ADMIN deactivates member M
- THEN M cannot access the API and the Clerk session is no longer usable for it

#### Scenario: Delete member
- WHEN the GYM_ADMIN deletes member M
- THEN the local user, owned data, media objects and Clerk user are removed

#### Scenario: Delete rejected registration
- GIVEN member `ana` is REJECTED
- WHEN the GYM_ADMIN deletes her
- THEN the local row and the Clerk user are removed and the username `ana` is free

#### Scenario: Delete pending registration
- GIVEN member `ana` is `AWAITING_APPROVAL`
- WHEN the GYM_ADMIN deletes her
- THEN the local row and the Clerk user are removed and the cap slot is released

#### Scenario: Deactivate does not apply to pending states
- GIVEN member `ana` is `AWAITING_APPROVAL` or REJECTED
- WHEN the GYM_ADMIN attempts deactivate
- THEN the request is refused with a conflict and the status is unchanged (approve, reject or delete apply instead)

## Assumptions

- A1: Deactivation of pending or rejected users is refused to keep the status machine unambiguous; design may allow it if equivalent.
