# Design: Exercise Media Carousel

## Technical Approach

Add an ordered 0..3 image gallery (`exercise_image`) next to the existing single `exercise.media_id`, owned by the `catalog` module, delivered through the existing `media` module (EXERCISE_MEDIA, private bucket, signed GET). Galleries are replaced whole (A1); labels and alt text come from the clients (A2); custom exercises share the model with gym scope (A3). A flag-gated CLI runner imports the 60 images; a guarded SQL migration rewrites the 60 descriptions as plain paragraphs separated by blank lines (limit 2000). Web and Android render a carousel; Android gets a new exercise detail screen (A4). Migration numbers below are `V{A}` (schema) and `V{B}` (descriptions), assigned at merge time.

## Architecture Decisions

| Decision | Options | Choice and rationale |
|---|---|---|
| Gallery storage | Array column on `exercise`; child table | **Child table** `exercise_image`: FK per media (cleanup races fail safely, as V11 intends), RLS derived like `exercise_translation` |
| Write API | Per-image POST/DELETE/reorder; whole replace | **`PUT .../images` with `mediaIds[]`** (order = position): one idempotent call, no gaps, matches A1 |
| Replaced media | `MediaDiscarder`; unreferenced cleanup | **Cleanup** (24h grace). `MediaDiscarder` only allows owner-bound purposes; `CleanUpMediaUseCase` already reaps replaced exercise media |
| Signed URLs on lists | `MediaReader.signedGetUrl` per image; batch | **New `MediaReader.signedGetUrls(ids)`**: one `media_object` query per page instead of up to 150 |
| Error codes | New codes; existing | **Existing** `VALIDATION_FAILED`/`FORBIDDEN`/`NOT_FOUND` cover every failure, so neither `ErrorCode` nor a new `*Problem` schema changes |
| Import upload path | Presigned PUT via HTTP from the server; direct put | **New `media.api.MediaImporter`** using a new `ObjectStorage.put`: no synthetic owner needed (`CompleteMediaUploadUseCase` requires `owner == caller.userId`), no HTTP client; Modulith forbids catalog reaching `media.application` |
| Import idempotence | Content hash; gallery presence | **Skip exercises with a non-empty gallery** unless `--replace`; deterministic, resumable after a partial run |
| Description format | Headings; plain paragraphs | **Plain paragraphs** split on `\n\n`; clients render one `<p>`/`Text` per paragraph |
| Android navigation | Nav library; state-driven overlay | **State-driven overlay** like `TrainerScreen` + `BackHandler`; the detail ViewModel lives in the member's `ViewModelStore` |

## Data Model

```sql
-- V{A}__exercise_image.sql
create table exercise_image
(
    exercise_id uuid        not null references exercise (id) on delete cascade,
    position    smallint    not null,
    media_id    uuid        not null references media_object (id),
    created_at  timestamptz not null default now(),
    primary key (exercise_id, position),
    constraint exercise_image_position_valid check (position between 1 and 3),
    constraint exercise_image_media_once unique (exercise_id, media_id)
);
create index exercise_image_media_idx on exercise_image (media_id); -- reference checker + FK check on media delete

alter table exercise_image enable row level security;
alter table exercise_image force row level security;
create policy exercise_image_read on exercise_image for select
    using (exists (select 1 from exercise e where e.id = exercise_id));
create policy exercise_image_write on exercise_image
    using (exists (select 1 from exercise e where e.id = exercise_id and (e.gym_id = app_gym_id() or app_is_privileged())))
    with check (exists (select 1 from exercise e where e.id = exercise_id and (e.gym_id = app_gym_id() or app_is_privileged())));
```

Contiguity (1..n) is enforced by the domain, not the DB.

## Backend (catalog, media)

- `catalog.domain`: `ExerciseText.MAX_DESCRIPTION = 2000`; `ExerciseGallery(mediaIds: List<UUID>)` validates size <= 3, distinct; `IMAGE_TYPES = {image/png, image/jpeg, image/webp}`.
- `catalog.application`: port `ExerciseImageRepository { findByExercises(ids): Map<UUID, List<GalleryImage>>; replace(exerciseId, mediaIds) }` (delete + insert, same tx). `requireExerciseImage(gymId, mediaId)` extends `requireExerciseMedia` with the type check. New methods `ManageGlobalExercisesUseCase.replaceImages(id, mediaIds)` (SUPERADMIN, `global(id)`) and `ManageCustomExercisesUseCase.replaceImages` (GYM_ADMIN, `editable(id, gymId)`, so a global is 403, another gym's 404); both `exercises.lock(id)` first. `ExerciseView`/`PlatformExerciseView` gain `images: List<ImageView(position, mediaId, url)>`; an image whose URL is null is omitted.
- `catalog.adapter.out.persistence`: `JdbcExerciseImageRepository`; `JdbcExerciseMediaReferences` queries `exercise` UNION `exercise_image`.
- `media.api`: `MediaReader.signedGetUrls(ids: Set<UUID>): Map<UUID, String>`; `MediaImporter.importGlobal(purpose, contentType, bytes): UUID` (SUPERADMIN context, `MediaRules` type/size). Implementation: insert PENDING (tx) → `ObjectStorage.put` → HEAD → `markReady(etag)` (tx). A crash leaves a PENDING row the cleanup reaps.

## Endpoints and Schemas (`contracts/openapi/openapi.yaml`, additive)

| Operation | Auth | Body | 200 |
|---|---|---|---|
| `PUT /exercises/{id}/images` `replaceExerciseImages` | GYM_ADMIN, own custom | `ReplaceExerciseImagesRequest` | `Exercise` |
| `PUT /platform/exercises/{id}/images` `replacePlatformExerciseImages` | SUPERADMIN, global | same | `PlatformExercise` |

Responses 400/401/403(`ForbiddenOrBlocked`)/404/503 as siblings. New schemas: `ExerciseImage {position: 1..3, mediaId: uuid, url: uri}` (all required; `url` is a credential); `ReplaceExerciseImagesRequest {mediaIds: uuid[], maxItems 3, uniqueItems}`, `additionalProperties: false`. `Exercise.images` and `PlatformExercise.images` (required arrays, maxItems 3). `description.maxLength` 1000 → 2000 in `CreateExerciseRequest`, `UpdateExerciseRequest`, `ExerciseTranslation`. If oasdiff flags `ExerciseTranslation` (shared by `PlatformExercise` responses), split a request-only `ExerciseTranslationInput`.

## Import Command

```
java -jar backend.jar --import-exercise-images --dir=/path [--dry-run] [--replace]
```

`main` handles the flag like `--bootstrap-superadmin` (props `catalog.image-import.enabled=true`, `identity.reconciler.enabled=false`, `media.cleanup.enabled=false`, `server.port=0`). `ExerciseImageImportRunner` (`catalog.adapter.in.cli`, `@ConditionalOnProperty`, `ExitCodeGenerator`) binds `TenantContext(null, null, SUPERADMIN)`.

`{dir}/manifest.json`:

```json
{ "exercises": [ { "en": "Bench press", "images": ["bench-1.png", "bench-2.png", "bench-3.png"] } ] }
```

```
Runner          GlobalUseCase      MediaImporter     R2      DB
  |-- validate all (manifest, files, magic bytes, <=5 MB, en name -> exactly 1 active global) --|
  |-- list(100) --->|                                               (fail => exit 1, nothing written)
  | per exercise: gallery non-empty && !replace -> SKIPPED
  |   dry-run -> WOULD_IMPORT
  |   else for each file ------------> importGlobal --> put/HEAD --> READY row
  |   replaceImages(id, ids) ->|----------------------------------------> exercise_image
  |-- print summary per exercise (ids only, never URLs); exit 0, or 1 if any failed
```

## Web (React 19, TanStack Query via orval)

- `web/src/shared/catalog/ExerciseCarousel.tsx`: `section` with `aria-roledescription="carousel"` and label; slides `role="group"`, `aria-roledescription="slide"`; prev/next buttons (labelled, disabled at ends, no wrap); "Step 2 of 3: Key movement" in `aria-live="polite"`; ArrowLeft/ArrowRight; pointer swipe; no autoplay; alt `{name}, step N of M: {label}` from i18n. Each image uses `useSignedUrlRefreshOnError`.
- `ExerciseThumbnail` (step 1, else existing media) in `ExercisesPage` and `PlatformExerciseItem`; carousel in `ExerciseDetailPage` and `PlatformExerciseItem`.
- `shared/catalog/ExerciseGalleryEditor.tsx`: 3 slots, upload via `useMediaUpload` (png/jpeg/webp), move up/down buttons, remove, Save → orval mutation, then `invalidateExercises`/`invalidatePlatformExercises`. Identity by `mediaId` (no `mediaUrl.split` hack).
- `shared/catalog/ExerciseDescription.tsx`: one `<p>` per paragraph; forms raise `maxLength` to 2000 with a counter.

## Android (Compose, Hilt, generated client)

- `core/data`: `ExerciseDetail(id, name, description, images)` + `CatalogRepository.exercise(id)` over `CatalogApi.getExercise`; 404 maps to `NotFound` (retired exercises).
- New `feature/exercise`: `ExerciseDetailViewModel` (`open(id, fallbackName)`, `close()`, `refreshOnce()`), `ExerciseDetailScreen` with `HorizontalPager`, labelled prev/next `IconButton`s, step text + dots, `semantics { stateDescription }`, `AsyncImage` keyed `exercise-image:{mediaId}` (memory and disk keys; URL never a key), description `Text` per paragraph.
- Entry points: `TrainingScreen` and `MyProgramsScreen` rows (member) and `MemberDetailScreen` (trainer). Host renders the overlay first in its `when`, with `BackHandler(close)`; the ViewModel is resolved inside `MemberScope`, so switching member drops it.
- Generated client: new schemas have no enums, so the regex patches in `core/network/build.gradle.kts` stay valid; the build guard proves it.

## Description Migration (`V{B}__global_exercise_descriptions.sql`)

Same pattern as V10: transactional, lifts FORCE RLS on `exercise` and `exercise_translation` for its statements (the update joins both), then a temp table `(en_name, locale, v10_text, new_text)` with 60 rows and one guarded `update`: global exercise, exactly one active global with that `en` name, `locale` match, and `description = v10_text`. A `DO` block raises a NOTICE with the count of unmatched rows. Rollback is a forward migration with the columns swapped.

## Testing Strategy

| Layer | What | How |
|---|---|---|
| Unit | `ExerciseGallery`, 2000 limit, manifest parsing, runner planning | JUnit 5 |
| Integration | Use case permissions (403 global for GYM_ADMIN, 404 other gym, gif/mp4/foreign/not-ready/4/duplicate → 400); RLS on `exercise_image`; checker protects gallery, replaced media reaped, cascade on custom delete; runner dry-run writes nothing, second run skips; V{B} skips edited rows | Testcontainers, fake `ObjectStorage` |
| Contract | oasdiff no breaking change; V1-V15 checksums | CI |
| Web | Carousel keys/buttons/aria, editor payload order, paragraphs | Vitest + Testing Library |
| Android | ViewModel states (load, 404, refresh once), repository mapping | JUnit + fakes, MockWebServer |

## Rollout

Slices 1-6 as in the proposal (feature-branch-chain). Deploy backend (schema + API, empty galleries), apply V{B}, run the importer with `--dry-run` in prod, then for real, verify, then ship web, then Android. Clients hide the carousel when `images` is empty.

## Risks / Open Questions

- [ ] oasdiff on the response `maxLength` increase (fallback defined above).
- [ ] Retired exercises return 404 from `getExercise`; Android shows the fallback name and "details unavailable".
- [ ] Image weight: 1024px PNGs; WebP conversion before import recommended (manifest accepts webp).
- [ ] Runner must run with prod R2 + DB credentials; operator runbook required.
