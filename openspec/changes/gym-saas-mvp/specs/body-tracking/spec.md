# Body Tracking Specification

Body measurements and private progress photos. Sensitive personal data.

## ADDED Requirements

### Requirement: Body data

A MEMBER MUST be able to record and edit height (cm), current weight (kg) and target weight (kg). Values MUST be within plausible ranges (assumption A1: height 80-250 cm, weight 20-400 kg). Weight history is out of scope; only the current value (plus each photo's snapshot) is stored.

#### Scenario: Update weight
- WHEN member M sets current weight to 82.5 kg
- THEN the profile shows 82.5 kg

#### Scenario: Out-of-range value
- WHEN M submits 5 kg or 900 kg
- THEN the request is rejected

#### Scenario: Expired member
- WHEN an expired member edits body data
- THEN the response is 403 `MEMBERSHIP_EXPIRED`

### Requirement: Progress photos

A MEMBER MUST be able to upload progress photos (JPEG, PNG or WebP, up to 8 MB, assumption A1). Each photo MUST store `taken_at` (server timestamp with timezone) and an optional weight snapshot. Photos MUST be listed newest first, showing date, time (in gym timezone) and weight snapshot. Upload MUST use presigned URLs with keys prefixed `gym/{gym_id}/`.

#### Scenario: Upload
- WHEN M uploads a JPEG with weight 82 kg
- THEN a photo record is created with `taken_at` and weight 82

#### Scenario: Invalid file
- WHEN M uploads a PDF or a 20 MB image
- THEN the upload is rejected

#### Scenario: Delete photo
- WHEN M deletes a photo
- THEN the record and storage object are removed

### Requirement: Privacy and access

Photos and body data MUST be visible only to the member, the member's assigned trainer, and the gym admin of that gym. SUPERADMIN MUST NOT have access. Photos MUST be served only through short-lived signed URLs issued after an authorization check; URLs MUST NOT be guessable or permanent. Trainers and admins MUST have read-only access.

#### Scenario: Assigned trainer views
- THEN the trainer receives signed URLs for M's photos

#### Scenario: Non-assigned trainer
- WHEN a trainer not assigned to M requests M's photos
- THEN the response is 403/404 and no URL is issued

#### Scenario: Cross-tenant
- WHEN a user of gym B requests a photo of gym A (by id or by object key)
- THEN access is denied and no URL is issued

#### Scenario: Superadmin
- WHEN a SUPERADMIN requests any member photo
- THEN the response is 403

#### Scenario: URL expiry
- GIVEN a signed URL past its TTL
- THEN storage rejects it

#### Scenario: Trainer cannot modify
- WHEN a TRAINER tries to upload or delete a member's photo
- THEN the response is 403

### Requirement: Deletion with member

Deleting a member MUST delete their body data, photo records and photo objects from storage. The deletion MUST be complete before the operation is reported successful, or MUST be retried until complete (assumption A2). Deactivation MUST NOT delete data.

#### Scenario: Delete member
- WHEN the GYM_ADMIN deletes member M
- THEN all of M's photos, objects and body data are removed

#### Scenario: Storage failure
- GIVEN object removal fails
- THEN the failure is recorded and retried; no photo remains reachable via any URL

### Requirement: Profile photo

A MEMBER MAY set an avatar photo, stored under `gym/{gym_id}/` with the same privacy rules.

#### Scenario: Avatar
- WHEN M uploads an avatar
- THEN it is visible to M, their trainer and gym admin only

## Assumptions

- A1: Ranges and file limits are MVP defaults.
- A2: Hard delete with retry for member deletion; LGPD/Peru review is an open risk and may add retention rules.
- A3: Photos of a member who leaves a trainer become inaccessible to that trainer immediately.
