# Tenant Management Delta Specification

Delta relative to `openspec/changes/gym-saas-mvp/specs/tenant-management/spec.md`.

## ADDED Requirements

### Requirement: Member self-registration setting

Each gym MUST have a boolean setting `member_self_registration`, default `false` for new and existing gyms. A GYM_ADMIN MUST be able to read and change it for their own gym only, from the web Settings page. It MUST NOT be editable by TRAINER, MEMBER, or by a GYM_ADMIN of another gym, and the SUPERADMIN MAY read it. Disabling it MUST stop new registrations immediately and MUST NOT affect existing pending, rejected or active users. The setting MUST NOT be part of the gym branding delivered to other gyms' users beyond what the public refusal reveals (see `member-self-registration`).

#### Scenario: Default off
- GIVEN a gym created before or after this change
- THEN `member_self_registration` is `false`

#### Scenario: Admin enables
- WHEN the GYM_ADMIN of gym A turns the setting on
- THEN registrations for gym A are accepted subject to abuse controls

#### Scenario: Admin disables with pending requests
- GIVEN gym A has 5 pending requests
- WHEN the GYM_ADMIN turns the setting off
- THEN new registrations are refused with `REGISTRATION_UNAVAILABLE` and the 5 pending requests remain approvable

#### Scenario: Non-admin cannot change
- WHEN a TRAINER or MEMBER attempts to change the setting
- THEN the response is 403 and the value is unchanged

#### Scenario: Cross-tenant change blocked
- WHEN a GYM_ADMIN supplies gym B's id when changing the setting
- THEN the client-supplied id is ignored or rejected and gym B is unchanged

## MODIFIED Requirements

### Requirement: Branding and language (gym admin)

A GYM_ADMIN MUST be able to upload or replace the gym logo, change the gym language, and change the gym's member self-registration setting. Logo upload MUST accept PNG, JPEG or WebP up to 2 MB (assumption A1) and MUST be stored under key prefix `gym/{gym_id}/`. A GYM_ADMIN MUST NOT edit another gym's branding or settings, nor the code, timezone, status or validity of their own gym.

(Previously: the GYM_ADMIN could change only logo and language.)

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

## Assumptions

- A1 (baseline, retained): Logo limits (formats, 2 MB) are MVP defaults.
- A2: The setting is not a protected column; a GYM_ADMIN edits it directly for their own gym.
