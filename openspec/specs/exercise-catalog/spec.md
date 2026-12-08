# Exercise Catalog Specification

Global translated catalog (managed by SUPERADMIN) plus per-gym custom exercises (managed by GYM_ADMIN), with media.

Materialized from the `gym-saas-mvp` baseline (`openspec/changes/gym-saas-mvp/specs/exercise-catalog/spec.md`, not yet archived) with the `exercise-media-carousel` delta applied. Requirements marked MODIFIED in that delta replace the baseline requirement of the same name in full.

## Requirements

### Requirement: Global catalog

SUPERADMIN MUST be able to create, edit and retire global exercises (`gym_id = null`). Each global exercise MUST have translated names and descriptions for `es`, `en` and `pt-BR`, a muscle group, equipment, optional primary media (video, animation or image) and an optional step-image gallery (0..3 images, see `exercise-image-gallery`). Global exercises MUST be readable by all authenticated gym users and MUST NOT be editable by them, including their galleries. Exercise responses MUST include an `images` array.

#### Scenario: Global exercise in user's language
- GIVEN a gym with language `pt-BR`
- WHEN a member lists exercises
- THEN global exercises show their `pt-BR` name and description and their ordered `images`

#### Scenario: Missing translation
- GIVEN a global exercise lacking `pt-BR`
- THEN it MUST NOT be creatable that way: creation requires all three languages

#### Scenario: Gym admin cannot edit global
- WHEN a GYM_ADMIN edits a global exercise or its gallery
- THEN the response is 403

### Requirement: Custom exercises per gym

GYM_ADMIN MUST be able to create, edit and delete custom exercises scoped to their gym, with a single-language name and description (up to 2000 characters), muscle group, equipment, optional primary media and an optional gallery of 0..3 images under scope `gym/{id}/`. Custom exercises and their images MUST be visible only to users of that gym and MUST NOT be editable by other gyms.

#### Scenario: Create custom exercise
- GIVEN a GYM_ADMIN of gym A
- WHEN they create "Sled push" with a video
- THEN it is visible to gym A's users with `images` as an empty array

#### Scenario: Isolation
- GIVEN gym A's custom exercise X with images
- WHEN a user of gym B lists or fetches X by id
- THEN X and its image URLs are not returned (404/not listed)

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

Media MUST be uploaded to private S3-compatible storage via short-lived presigned upload URLs. Gym media keys MUST be prefixed `gym/{gym_id}/`; global media MUST use a `global/` prefix. Media, including gallery images, MUST be served via short-lived presigned download URLs issued only to authorized users. Limits: video MP4 up to 50 MB, image/animation up to 5 MB; gallery images MUST be png, jpeg or webp with purpose `EXERCISE_MEDIA`.

#### Scenario: Upload for own gym
- GIVEN a GYM_ADMIN of gym A
- WHEN they request an upload URL for a custom exercise image
- THEN the URL targets a key under `gym/{A.id}/` and expires shortly

#### Scenario: Media for other gym denied
- GIVEN gym A's custom exercise image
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

Deleting a custom exercise used by any program MUST be blocked or soft-retired so existing programs and logs remain valid and readable. Retired exercises MUST NOT be selectable for new program entries and MUST keep their gallery readable where they are still displayed. Deleting an unused custom exercise MUST remove the exercise, its primary media and its gallery rows, and release the gallery media for cleanup.

#### Scenario: Delete used exercise
- GIVEN custom exercise X with images is in an active member's program
- WHEN the GYM_ADMIN deletes X
- THEN X is retired, remains displayed with its images in existing programs, and is hidden from the picker

#### Scenario: Delete unused exercise
- GIVEN custom exercise X with 3 images and no usage
- WHEN the GYM_ADMIN deletes X
- THEN X, its media and its gallery rows are removed and the image media is released for cleanup

### Requirement: Description length and format

Exercise descriptions (global translations and custom exercises) MUST accept up to 2000 characters. The limit MUST be enforced consistently in the domain, the OpenAPI request schemas and the web forms. A description is plain text: paragraphs separated by blank lines, with no markup and no mandatory headings. Clients MUST preserve line breaks when rendering. Input longer than 2000 characters MUST be rejected with a validation error.

#### Scenario: Description at the limit
- WHEN a SUPERADMIN or GYM_ADMIN saves a description of exactly 2000 characters
- THEN it is accepted

#### Scenario: Description over the limit
- WHEN a description has 2001 characters
- THEN it is rejected with a validation error and the stored description is unchanged

#### Scenario: Previously valid description
- GIVEN an existing description of up to 1000 characters
- THEN it remains valid and unchanged

#### Scenario: Line breaks preserved
- GIVEN a description with three paragraphs separated by blank lines
- WHEN it is shown on web or Android
- THEN the paragraph breaks are visible

#### Scenario: Markup is not interpreted
- GIVEN a description containing `*` or `#` characters
- THEN they are shown literally as text

### Requirement: Rewritten global exercise descriptions

The 20 seeded global exercises MUST receive rewritten descriptions in `es`, `en` and `pt-BR` (60 total) through "the description migration". Each description MUST be at most 200 words and SHOULD cover starting position, execution, breathing, common mistakes and muscles worked, as plain paragraphs. The update MUST match the global exercise via its `en` name and MUST be guarded by the original seeded description: a row is updated only if its current description equals the originally seeded text. Rows whose description was edited since seeding MUST NOT be overwritten. Applied migrations MUST NOT be modified, and the migration number is assigned at merge time.

#### Scenario: Untouched seed rows updated
- GIVEN a global exercise whose translations still hold the originally seeded descriptions
- WHEN the description migration runs
- THEN all three translations are replaced with the new text

#### Scenario: Edited row preserved
- GIVEN a SUPERADMIN edited the `es` description of a global exercise before the migration
- WHEN the description migration runs
- THEN that `es` row is unchanged and the other untouched rows of that exercise are updated

#### Scenario: Renamed exercise unmatched
- GIVEN a global exercise whose `en` name no longer matches
- WHEN the description migration runs
- THEN its rows are not modified, the migration does not fail, and the unmatched rows are reportable for manual fix

#### Scenario: Word and length bounds
- THEN every new description is at most 200 words and at most 2000 characters

#### Scenario: Migration re-application safety
- THEN previously applied migrations are byte-identical (checksums unchanged) and the description migration is a new file

#### Scenario: Rollback
- WHEN a forward migration restores the original text using the same guard
- THEN only rows still holding the new text are restored

## Assumptions

- A1 (baseline, retained): Global exercises require es/en/pt-BR translations.
- A2 (baseline, retained): Custom exercises are single-language.
- A3 (baseline, retained): Media limits are MVP defaults.
- A4 (baseline, retained): Soft retire for used exercises.
- A5: The 2000-character limit applies identically to global translations and custom descriptions.
- A6: 200 words in es/pt-BR is about 1,300 characters, so 2000 leaves headroom.
