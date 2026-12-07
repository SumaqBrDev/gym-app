# Exercise Catalog Specification

Global translated catalog (managed by SUPERADMIN) plus per-gym custom exercises (managed by GYM_ADMIN), with media.

## ADDED Requirements

### Requirement: Global catalog

SUPERADMIN MUST be able to create, edit and retire global exercises (`gym_id = null`). Each global exercise MUST have translated names and descriptions for `es`, `en` and `pt-BR`, a muscle group, equipment, and optional media (video, animation or image). Global exercises MUST be readable by all authenticated gym users and MUST NOT be editable by them.

#### Scenario: Global exercise in user's language
- GIVEN a gym with language `pt-BR`
- WHEN a member lists exercises
- THEN global exercises show their `pt-BR` name and description

#### Scenario: Missing translation
- GIVEN a global exercise lacking `pt-BR`
- THEN it MUST NOT be creatable that way: creation requires all three languages (assumption A1)

#### Scenario: Gym admin cannot edit global
- WHEN a GYM_ADMIN edits a global exercise
- THEN the response is 403

### Requirement: Custom exercises per gym

GYM_ADMIN MUST be able to create, edit and delete custom exercises scoped to their gym, with a single-language name and description (assumption A2), muscle group, equipment and optional media. Custom exercises MUST be visible only to users of that gym and MUST NOT be editable by other gyms.

#### Scenario: Create custom exercise
- GIVEN a GYM_ADMIN of gym A
- WHEN they create "Sled push" with a video
- THEN it is visible to gym A's users in the catalog

#### Scenario: Isolation
- GIVEN gym A's custom exercise X
- WHEN a user of gym B lists or fetches X by id
- THEN X is not returned (404/not listed)

#### Scenario: Trainer cannot create
- WHEN a TRAINER or MEMBER creates a custom exercise
- THEN the response is 403

### Requirement: Search and filter

The catalog MUST support text search (in the user's language) and filtering by muscle group and equipment, returning global plus own-gym exercises together, with pagination.

#### Scenario: Filter by muscle group
- WHEN a member filters by `chest`
- THEN global and own-gym chest exercises are returned and no other gym's

#### Scenario: No results
- WHEN a search matches nothing
- THEN an empty list is returned, not an error

### Requirement: Media upload and access

Media MUST be uploaded to private S3-compatible storage via short-lived presigned upload URLs. Gym media keys MUST be prefixed `gym/{gym_id}/`; global media MUST use a `global/` prefix. Media MUST be served via short-lived presigned download URLs issued only to authorized users. Limits (assumption A3): video MP4 up to 50 MB, image/animation up to 5 MB.

#### Scenario: Upload for own gym
- GIVEN a GYM_ADMIN of gym A
- WHEN they request an upload URL for a custom exercise video
- THEN the URL targets a key under `gym/{A.id}/` and expires shortly

#### Scenario: Media for other gym denied
- GIVEN gym A's custom exercise video
- WHEN a user of gym B requests a download URL for it
- THEN no URL is issued

#### Scenario: Expired signed URL
- GIVEN a signed URL older than its TTL
- WHEN it is used
- THEN storage rejects it

#### Scenario: Oversize file
- WHEN the upload exceeds the limit
- THEN it is rejected and no media is attached

### Requirement: Deletion and usage

Deleting a custom exercise used by any program MUST be blocked or soft-retired so existing programs and logs remain valid and readable (assumption A4). Retired exercises MUST NOT be selectable for new program entries.

#### Scenario: Delete used exercise
- GIVEN custom exercise X is in an active member's program
- WHEN the GYM_ADMIN deletes X
- THEN X is retired, remains displayed in existing programs, and is hidden from the picker

#### Scenario: Delete unused exercise
- THEN X and its media are removed

## Assumptions

- A1: Global exercises require es/en/pt-BR translations.
- A2: Custom exercises are single-language; shown unchanged to all users of the gym.
- A3: Media size limits are MVP defaults not specified in the proposal.
- A4: Soft retire over hard delete for used exercises.
