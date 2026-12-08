# Exercise Image Gallery Specification (new capability)

Ordered 0..3 step images (start, key movement, end) per exercise, separate from the exercise's existing video/animation/image media (`media_id`/`media_type`, unchanged).

## ADDED Requirements

### Requirement: Gallery shape and replace semantics

Each exercise (global or custom) MUST have a gallery of 0 to 3 images. Positions MUST be integers 1..3, unique per exercise and contiguous starting at 1 (a gallery of N images uses positions 1..N). A gallery update MUST replace the whole gallery atomically; partial per-position edits are not supported. Partial galleries (1 or 2 images) MUST be accepted and rendered as-is. The gallery MUST NOT alter or depend on the exercise's primary media.

#### Scenario: Replace with three images
- GIVEN an exercise with an empty gallery
- WHEN an authorized caller replaces the gallery with 3 ordered images
- THEN the exercise has images at positions 1, 2, 3 in the submitted order

#### Scenario: Replace overwrites previous gallery
- GIVEN an exercise with 3 images
- WHEN an authorized caller replaces the gallery with 1 image
- THEN the exercise has exactly one image at position 1 and the former images are no longer linked

#### Scenario: Clear gallery
- GIVEN an exercise with 2 images
- WHEN an authorized caller replaces the gallery with an empty list
- THEN the gallery is empty and the request succeeds

#### Scenario: Too many images
- WHEN a caller submits 4 images
- THEN the request is rejected with a validation error and the existing gallery is unchanged

#### Scenario: Non-contiguous or duplicate positions
- WHEN a caller submits positions {1,3} or {1,1,2} or a position outside 1..3
- THEN the request is rejected with a validation error and the existing gallery is unchanged

#### Scenario: Same media twice
- WHEN a caller submits the same media id in two positions
- THEN the request is rejected with a validation error and the existing gallery is unchanged

#### Scenario: Atomicity
- GIVEN an exercise with a valid gallery
- WHEN a replace request fails any check
- THEN no part of the new gallery is applied

### Requirement: Media validation for gallery images

Every media id in a gallery MUST reference an existing, completed upload that is an image (png, jpeg or webp), at most 5 MB, with purpose `EXERCISE_MEDIA`. The media scope MUST match the exercise scope: `global/` for global exercises, `gym/{gym_id}/` of the owning gym for custom exercises. Video and animation types MUST be rejected in the gallery. New error codes for gallery failures MUST be declared only in dedicated `*Problem` schemas and MUST NOT be added to the shared `ErrorCode` enum.

#### Scenario: Wrong media type
- WHEN a caller submits a media id whose type is MP4 video or GIF animation
- THEN the request is rejected and the gallery is unchanged

#### Scenario: Wrong purpose
- WHEN a caller submits a media id whose purpose is not `EXERCISE_MEDIA`
- THEN the request is rejected and the gallery is unchanged

#### Scenario: Scope mismatch on global exercise
- GIVEN a global exercise
- WHEN a caller submits media stored under `gym/{id}/`
- THEN the request is rejected

#### Scenario: Scope mismatch on custom exercise
- GIVEN a custom exercise of gym A
- WHEN a caller submits media under `global/` or under another gym's prefix
- THEN the request is rejected

#### Scenario: Unknown or incomplete media
- WHEN a caller submits a media id that does not exist or whose upload is not completed
- THEN the request is rejected and the gallery is unchanged

#### Scenario: Oversize image
- WHEN a submitted image exceeds 5 MB
- THEN it is rejected at upload and cannot be attached to a gallery

#### Scenario: Error contract isolation
- THEN gallery-specific error codes appear only in dedicated `*Problem` schemas and the shared `ErrorCode` enum is unchanged

### Requirement: Gallery management authorization

SUPERADMIN MUST be able to replace the gallery of global exercises via `PUT /platform/exercises/{id}/images`. GYM_ADMIN MUST be able to replace the gallery of custom exercises of their own gym via `PUT /exercises/{id}/images`. No other role may modify any gallery.

#### Scenario: Superadmin manages global gallery
- WHEN a SUPERADMIN replaces the gallery of a global exercise
- THEN the request succeeds

#### Scenario: Gym admin cannot change global gallery
- WHEN a GYM_ADMIN replaces the gallery of a global exercise
- THEN the response is 403 and the gallery is unchanged

#### Scenario: Gym admin manages own custom gallery
- GIVEN a custom exercise of gym A
- WHEN a GYM_ADMIN of gym A replaces its gallery
- THEN the request succeeds

#### Scenario: Cross-gym isolation
- GIVEN a custom exercise of gym A
- WHEN a GYM_ADMIN of gym B attempts to replace its gallery or read its images
- THEN the exercise is not found (404) and nothing changes

#### Scenario: Trainer and member denied
- WHEN a TRAINER or MEMBER calls either gallery endpoint
- THEN the response is 403

#### Scenario: Superadmin on custom exercise via platform endpoint
- WHEN a SUPERADMIN calls `PUT /platform/exercises/{id}/images` with a custom exercise id
- THEN the request is rejected (not found) because the platform endpoint is global-only

#### Scenario: Unauthenticated
- WHEN a caller without a valid token calls a gallery endpoint
- THEN the response is 401

### Requirement: Gallery read model

Exercise DTOs returned to members, trainers and admins MUST expose an additive `images` array ordered by `position` ascending. Each element MUST contain `position` and a short-lived presigned download URL issued only to users authorized to see that exercise. An exercise with no gallery MUST return an empty `images` array. Alt text and step labels MUST NOT be stored or returned per image; clients generate them.

#### Scenario: Ordered images with signed URLs
- GIVEN an exercise with 3 images
- WHEN a member fetches it
- THEN `images` has 3 entries ordered by position 1, 2, 3, each with a presigned URL that expires shortly

#### Scenario: Trainer sees the same read model
- WHEN a trainer fetches or lists exercises
- THEN `images` is present with the same shape and ordering as for members

#### Scenario: Empty gallery
- GIVEN an exercise without images
- THEN `images` is `[]` (not null, not omitted)

#### Scenario: Catalog list includes images
- WHEN a user lists the catalog
- THEN each exercise item exposes its `images` so clients can show step 1 as a thumbnail

#### Scenario: Other gym's custom gallery hidden
- WHEN a user of gym B requests gym A's custom exercise
- THEN neither the exercise nor any image URL is returned

#### Scenario: Backward compatibility
- THEN existing fields (including `media_id`/`media_type`) are unchanged and the contract change is additive (no breaking change reported by oasdiff)

#### Scenario: Expired signed URL
- GIVEN an image URL older than its TTL
- WHEN it is used
- THEN storage rejects it

### Requirement: Gallery lifecycle and media retention

Gallery media MUST be treated as referenced by the catalog so that unreferenced-media cleanup never reaps images that belong to a gallery. Images removed by a replace MUST become unreferenced and MAY be reaped by cleanup. Deleting an unused custom exercise MUST delete its gallery rows and release its gallery media for cleanup. Retiring (soft-deleting) an exercise that is in use MUST keep its gallery intact and readable so existing programs and logs still show the images; the images MUST NOT be offered in the picker because the exercise itself is hidden from it.

#### Scenario: Cleanup preserves linked images
- GIVEN a gallery image attached to an exercise
- WHEN media cleanup runs
- THEN the media object is not reaped

#### Scenario: Replaced images are reaped
- GIVEN an image removed from a gallery by a replace
- WHEN media cleanup runs after the grace period
- THEN the unreferenced media object is reaped

#### Scenario: Delete unused custom exercise
- GIVEN a custom exercise with 3 gallery images and no program usage
- WHEN the GYM_ADMIN deletes it
- THEN the exercise and its gallery rows are removed and its image media is released for cleanup

#### Scenario: Retire used custom exercise
- GIVEN a custom exercise with a gallery that is in an active program
- WHEN the GYM_ADMIN deletes it
- THEN it is retired, its gallery is retained, and existing programs still show its images

#### Scenario: Retire global exercise
- WHEN a SUPERADMIN retires a global exercise
- THEN its gallery is retained and remains readable where the exercise is still displayed

### Requirement: Operator image import command

An operator-run, flag-gated command MUST import the 60 step images (20 global exercises x 3 steps) from a local folder plus a manifest keyed `en-name/step`, upload them under `global/` through the media port, complete the uploads and replace each global gallery. The command MUST support a dry-run mode that performs no writes, MUST report unmatched or invalid manifest entries, and MUST exit when finished. It MUST NOT run unless explicitly enabled. It MUST be idempotent.

#### Scenario: First run
- GIVEN 20 global exercises with empty galleries and a valid folder and manifest
- WHEN the operator runs the command enabled
- THEN each exercise ends with 3 images at positions 1..3 and the process exits

#### Scenario: Re-run is idempotent
- GIVEN a completed import
- WHEN the command runs again with the same inputs
- THEN no duplicate media objects are created, galleries are unchanged and the run reports 0 changes

#### Scenario: Partial failure recovery
- GIVEN a prior run that failed after some exercises
- WHEN the command runs again
- THEN already-linked exercises are skipped, remaining ones are imported and no exercise is left with a partial mixed gallery

#### Scenario: Dry run
- WHEN the command runs in dry-run mode
- THEN it reports what would be uploaded and linked and performs no uploads or database writes

#### Scenario: Unmatched manifest entry
- GIVEN a manifest entry whose `en-name` matches no global exercise, or a missing/non-image file
- THEN it is reported, that entry is skipped, and other exercises are still processed

#### Scenario: Disabled by default
- WHEN the application starts without the enabling flag
- THEN the command does not run

### Requirement: Carousel behavior on web and Android

Web and Android MUST render an exercise's images as a carousel ordered by position. The catalog list MUST show step 1 as the thumbnail; the exercise detail MUST show the full carousel. Navigation MUST be available by swipe and by previous/next buttons, with a visible position indicator (e.g. "2 / 3"). The carousel MUST NOT autoplay. When `images` is empty the carousel MUST be hidden and the existing media/description layout MUST render unchanged. With a single image, navigation controls MUST be hidden or disabled. Android MUST provide a new exercise detail screen reachable from the member training flow and the trainer program flow. Web MUST provide gallery management on the platform (SUPERADMIN, global) and gym (GYM_ADMIN, custom) exercise pages, replacing the whole gallery.

#### Scenario: Detail carousel
- GIVEN an exercise with 3 images
- WHEN a user opens its detail on web or Android
- THEN step 1 is shown with an indicator "1 / 3" and the user can reach steps 2 and 3 by swipe or button

#### Scenario: List thumbnail
- WHEN the catalog list renders an exercise with images
- THEN step 1 is the thumbnail

#### Scenario: No images
- GIVEN an exercise with an empty gallery
- THEN no carousel or empty placeholder is shown and the rest of the detail is unchanged

#### Scenario: Partial gallery
- GIVEN an exercise with 2 images
- THEN the carousel shows 2 steps with indicator "n / 2"

#### Scenario: No autoplay
- WHEN a carousel is displayed
- THEN it does not advance without user input

#### Scenario: Android entry points
- WHEN a member opens an exercise from their training, or a trainer opens one from a program
- THEN the exercise detail screen with the carousel opens

#### Scenario: Image load failure
- WHEN an image URL fails to load or has expired
- THEN the client shows a non-blocking fallback for that step and the remaining steps stay usable

#### Scenario: Management UI
- GIVEN a SUPERADMIN on a global exercise page or a GYM_ADMIN on an own custom exercise page
- WHEN they upload up to 3 images, reorder or remove them, and save
- THEN the whole gallery is replaced; a GYM_ADMIN sees no management controls on global exercises

### Requirement: Carousel accessibility and localization

Each image MUST have app-generated localized alt text in the form `{name}, step N of 3: Start | Key movement | End` (translated for es, en and pt-BR, with the exercise name in the user's language). For partial galleries, N of M MUST reflect the actual count while step labels follow position (1 Start, 2 Key movement, 3 End; with 2 images, labels are Start and End is assigned to the last image). The carousel MUST be operable by keyboard on web and by TalkBack/screen reader on Android, announce the current position changes, and provide touch targets and contrast meeting WCAG 2.1 AA.

#### Scenario: Localized alt text
- GIVEN a gym in `pt-BR` and an exercise with 3 images
- WHEN a screen reader focuses step 2
- THEN the alt text is the pt-BR equivalent of "{name}, step 2 of 3: Key movement"

#### Scenario: Keyboard operation on web
- WHEN a user tabs to the carousel
- THEN previous/next controls are focusable and operable with Enter/Space, and arrow keys move between steps

#### Scenario: Position announced
- WHEN the user moves to another step
- THEN the new position is announced politely to assistive technology (live region on web, accessibility event on Android)

#### Scenario: Controls labeled
- THEN previous, next and the position indicator have localized accessible names

#### Scenario: Reduced motion
- GIVEN the user prefers reduced motion
- THEN step transitions do not animate

## Assumptions

- A1: Gallery is replaced as a whole; partial galleries (1-2 images) are valid.
- A2: Alt text and step labels are app-generated and localized, never stored per image.
- A3: Custom exercises use the same gallery with single scope `gym/{id}/`.
- A4: Android has no exercise detail screen today; one is added.
- A5: Idempotence of the import is determined by existing gallery state per global exercise (matched by `en` name), not by file hash alone; exact mechanism is a design decision.
- A6: Alt label mapping for 2-image galleries (Start, End) is a spec-level default; design may refine.
