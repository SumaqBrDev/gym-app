# Tenant Management Specification

Gym (tenant) lifecycle: creation, activation, validity, timezone, language, branding. Only SUPERADMIN manages gyms; GYM_ADMIN edits own branding and language only.

## ADDED Requirements

### Requirement: Gym creation

The system MUST allow a SUPERADMIN to create a gym with: name, code, timezone (IANA), language (`es` | `en` | `pt-BR`), `valid_until` date, and a first GYM_ADMIN account. The gym code MUST be unique across the platform, lowercase alphanumeric (`[a-z0-9]`, 3-20 chars), and MUST NOT contain underscores. The gym code MUST be immutable after creation. A new gym MUST start with status ACTIVE.

#### Scenario: Create gym with first admin
- GIVEN a SUPERADMIN is authenticated
- WHEN they create a gym with code `fitcentral`, timezone `America/Sao_Paulo`, language `pt-BR`, valid_until in the future, and admin username `owner`
- THEN the gym is created ACTIVE
- AND a GYM_ADMIN user is provisioned per `account-provisioning`
- AND the generated password is shown once

#### Scenario: Duplicate gym code rejected
- GIVEN a gym with code `fitcentral` exists
- WHEN a SUPERADMIN creates another gym with code `fitcentral` (any casing)
- THEN the request is rejected with a conflict error
- AND no gym or Clerk user is created

#### Scenario: Invalid gym code rejected
- WHEN a SUPERADMIN submits code `fit_central` or `ab`
- THEN the request is rejected with a validation error

#### Scenario: Non-superadmin cannot create gyms
- GIVEN a GYM_ADMIN, TRAINER or MEMBER is authenticated
- WHEN they call the create-gym endpoint
- THEN the response is 403 and nothing is created

### Requirement: Gym update, activation and validity

A SUPERADMIN MUST be able to edit gym name, timezone, language, and `valid_until`, and to activate or deactivate a gym. Deactivation MUST NOT delete any data. Reactivation MUST restore access to all gym users without re-provisioning.

#### Scenario: Deactivate gym
- GIVEN an ACTIVE gym with logged-in users
- WHEN the SUPERADMIN deactivates it
- THEN status becomes INACTIVE
- AND subsequent requests by that gym's users are rejected per `identity-access`
- AND all gym data remains stored

#### Scenario: Reactivate gym
- GIVEN an INACTIVE gym
- WHEN the SUPERADMIN reactivates it with `valid_until` in the future
- THEN its users can authenticate and operate again with existing credentials

#### Scenario: Extend validity
- GIVEN a gym whose `valid_until` is yesterday
- WHEN the SUPERADMIN sets `valid_until` to a future date
- THEN the gym is no longer expired on the next request

### Requirement: Gym expiry semantics

A gym MUST be considered expired when the current date in the gym's timezone is after `valid_until`. The `valid_until` day itself MUST be treated as still valid.

#### Scenario: Last valid day
- GIVEN gym timezone `America/Lima` and `valid_until` = 2027-01-31
- WHEN a user makes a request at 2027-01-31 23:30 local time
- THEN the gym is not expired

#### Scenario: First expired day
- GIVEN the same gym
- WHEN a user makes a request at 2027-02-01 00:01 local time
- THEN the gym is expired

### Requirement: Branding and language (gym admin)

A GYM_ADMIN MUST be able to upload or replace the gym logo and change the gym language. Logo upload MUST accept PNG, JPEG or WebP up to 2 MB (assumption A1) and MUST be stored under key prefix `gym/{gym_id}/`. A GYM_ADMIN MUST NOT edit another gym's branding, code, timezone, status or validity.

#### Scenario: Upload logo
- GIVEN a GYM_ADMIN of gym A
- WHEN they upload a 500 KB PNG logo
- THEN the logo is stored under `gym/{A.id}/` and returned to clients of gym A as branding

#### Scenario: Logo rejected
- WHEN a GYM_ADMIN uploads a 5 MB file or a non-image file
- THEN the upload is rejected with a validation error and the previous logo is kept

#### Scenario: Admin cannot change validity
- GIVEN a GYM_ADMIN of gym A
- WHEN they attempt to change `valid_until` or status of gym A
- THEN the response is 403

#### Scenario: Cross-tenant branding edit blocked
- GIVEN a GYM_ADMIN of gym A
- WHEN they call a branding endpoint supplying gym B's id
- THEN the client-supplied id is ignored or rejected and gym B is unchanged

### Requirement: Branding delivery to clients

Authenticated users of a gym MUST receive their gym's name, logo (signed URL), language and timezone. Clients MUST NOT hardcode a gym brand.

#### Scenario: Member sees own gym brand
- GIVEN a member of gym A
- WHEN the app loads the gym profile
- THEN gym A's name, logo URL and language are returned
- AND no data about other gyms is returned

## Assumptions

- A1: Logo limits (formats, 2 MB) are not stated in the proposal; chosen as MVP defaults.
- A2: Gym timezone is a required field; IANA identifiers only.
- A3: Member validity is independent of gym validity (explore Q5).
