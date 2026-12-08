# Proposal: Exercise Media Carousel

## Intent

Members and trainers see a one-line description and at most one media per exercise, which is too little to learn correct technique. Add an ordered 3-step image carousel (start, key movement, end) and richer descriptions (up to 200 words per language covering starting position, execution, breathing, common mistakes, muscles worked) for the 20 seeded global exercises, without touching the existing video/animation media.

## Scope

### In Scope
- `exercise_image` gallery: up to 3 images per exercise, `position` 1..3, separate from `exercise.media_id`/`media_type` (unchanged).
- Additive API: `images[]` on exercise DTOs; replace-whole-gallery endpoints (`PUT /platform/exercises/{id}/images` SUPERADMIN, global; `PUT /exercises/{id}/images` GYM_ADMIN, own custom). Image types only (png/jpeg/webp, 5 MB, `EXERCISE_MEDIA` purpose). New error codes only in dedicated `*Problem` schemas, never in `ErrorCode`.
- Raise description limit from 1000 to 2000 chars (domain `Exercise.MAX_DESCRIPTION`, OpenAPI request schemas, web forms): 200 words in es/pt-BR is about 1,300 chars.
- New migration (V16+) with the 60 rewritten descriptions; applied migrations V1-V15 untouched.
- Operator one-off import command that uploads the 60 PNGs to R2 and links them.
- Web: carousel on catalog list (step 1 thumbnail) and detail; image management on platform and gym exercise pages.
- Android: new exercise detail screen with carousel, reachable from member training and trainer program flows.
- Accessibility: localized alt text per step from the app (`{name}, step N of 3: Start/Key movement/End`), swipe plus buttons, position indicator, no autoplay.

### Out of Scope
- Video/animation changes; member-uploaded images; new exercises; translating custom exercises; per-image captions authored by admins.

## Capabilities

### New Capabilities
- `exercise-image-gallery`: ordered 1..3 step images per exercise, management permissions, delivery via presigned GET, client carousel and accessibility.

### Modified Capabilities
- `exercise-catalog`: description limit 2000; global seed descriptions are structured (5 topics, max 200 words per locale); exercise DTOs expose `images`; deleting a custom exercise also releases its gallery media.

## Approach

- Schema: `exercise_image(exercise_id, position, media_id, created_at)`, PK `(exercise_id, position)`, check `position between 1 and 3`, FK to `media_object`, `on delete cascade` from exercise, RLS derived from `exercise` like `exercise_translation`. Catalog `MediaReferenceChecker` includes gallery media so cleanup never reaps it; replaced images become unreferenced and are reaped.
- Description migration: `UPDATE exercise_translation` matched by global exercise + `en` name, guarded by `description = <V10 original>` so any SUPERADMIN edit in production is never overwritten.
- Image delivery comparison:

| Option | Verdict |
|--------|---------|
| PNGs in repo resources + Java migration | Rejected: ~60-100 MB in git and jar forever; Flyway coupled to R2 |
| Manual upload via new web UI | Fallback: 60 uploads, error-prone, no audit |
| Operator runner (like `SuperadminBootstrapRunner`), flag-gated, reads a local folder + manifest (`en-name/step.png`), uploads via the media port, completes, PUTs gallery; idempotent, dry-run, exits | **Chosen** |

## Affected Areas

| Area | Impact | Description |
|------|--------|-------------|
| `backend/src/main/resources/db/migration/V16__exercise_image.sql`, `V17__global_exercise_descriptions.sql` | New | Table + RLS; descriptions |
| `backend/.../catalog/` | Modified | Gallery domain, use cases, controllers, reference checker, limit |
| `backend/.../catalog/adapter/in/cli/` | New | Import runner |
| `contracts/openapi/openapi.yaml` | Modified | Additive schemas/endpoints |
| `web/src/features/{admin,platform}/exercises/` | Modified | Carousel + management |
| `android/feature/` (new exercise detail), `core/data` | New/Modified | Carousel screen, model |

## Risks

| Risk | Likelihood | Mitigation |
|------|------------|------------|
| oasdiff flags response `maxLength` increase | Med | Run oasdiff early in slice 2; if flagged, drop `maxLength` from response schema only |
| Migration number collision with in-flight branches (e.g. `pr/20c`) | Med | Assign V numbers at merge time; rebase |
| Prod names edited, description update skips rows | Low | Guarded UPDATE; report unmatched rows; fix via UI |
| Long text unreadable (newlines dropped) | Med | Clients preserve line breaks; one paragraph per topic |
| Image weight on mobile | Med | Optional WebP conversion; Coil cache keyed by `mediaId` |
| Content accuracy/licensing | Low | Original text and Canva images only; reviewer sign-off |

## Rollback Plan

Clients hide the carousel when `images` is empty. Revert app PRs; `exercise_image` stays (additive) or a forward migration drops it. Descriptions: forward migration restores V10 text using the same guard. Uploaded R2 objects are reaped by cleanup once unlinked.

## Dependencies

- 60 PNGs (1024x1024) generated outside the repo; operator access to prod R2 + Neon.

## Success Criteria

- [ ] All 20 global exercises show 3 ordered images in web and Android, in es/en/pt-BR.
- [ ] All 60 descriptions are 200 words or fewer and cover the 5 topics.
- [ ] oasdiff reports no breaking changes; V1-V15 checksums unchanged.
- [ ] GYM_ADMIN cannot change global galleries (403); other gyms cannot see custom galleries.

## Slice Plan (feature-branch-chain, tracker `feat/exercise-media-carousel`)

1. Schema + domain + reference checker + 2000 limit.
2. Contract + endpoints + DTO `images`.
3. Description migration (content only).
4. Import runner + runbook.
5. Web carousel + management.
6. Android exercise detail + carousel.

## Proposal Question Round (automatic mode, assumptions for review)

- A1: Gallery is replaced as a whole (0-3 images, contiguous positions); partial galleries allowed and render as-is.
- A2: Alt text and step labels are app-generated, not stored per image.
- A3: Custom exercises use the same gallery, single scope `gym/{id}/`.
- A4: Android needs a new exercise detail screen; none exists today.
- Open: should descriptions use fixed localized section headings, or plain paragraphs?
