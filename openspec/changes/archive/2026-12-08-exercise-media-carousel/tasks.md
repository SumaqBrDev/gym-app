# Tasks: Exercise Media Carousel

## Review Workload Forecast

| Field | Value |
|-------|-------|
| Estimated changed lines | 2,800-3,400 total; 400-600 per PR (PR 3 and PR 6 may reach 650) |
| 400-line budget risk | High |
| Chained PRs recommended | Yes |
| Suggested split | PR 1 -> PR 2 -> PR 3 -> PR 4 -> PR 5 -> PR 6 |
| Delivery strategy | auto-chain |
| Chain strategy | feature-branch-chain |

Decision needed before apply: No
Chained PRs recommended: Yes
Chain strategy: feature-branch-chain
400-line budget risk: High

### Suggested Work Units

| Unit | Goal | Likely PR | Notes |
|------|------|-----------|-------|
| 1 | Schema, domain, reference checker, 2000 limit | PR 1 | base `feat/exercise-media-carousel` |
| 2 | Contract and endpoints | PR 2 | base PR 1 branch |
| 3 | Description migration V{B} and 60 texts | PR 3 | base PR 2 branch |
| 4 | Import command and runbook (fixture images) | PR 4 | base PR 3 branch |
| 5 | Web | PR 5 | base PR 4 branch |
| 6 | Android | PR 6 | base PR 5 branch |

Strict TDD: in every group, RED (failing test) precedes GREEN (implementation), then REFACTOR.

## PR 1: Schema, domain, checker, limit

- [x] 1.1 RED: unit tests for `ExerciseGallery` (size<=3, distinct, contiguous) and `MAX_DESCRIPTION = 2000` (gallery spec).
- [x] 1.2 GREEN: `ExerciseGallery`, `IMAGE_TYPES`, `ExerciseText.MAX_DESCRIPTION = 2000` in `catalog.domain`.
- [x] 1.3 RED: Testcontainers tests for RLS on `exercise_image`, cascade on custom delete, checker keeps linked gallery media.
- [x] 1.4 GREEN: Flyway `V{A}` (table, constraints, index, RLS); `ExerciseImageRepository` port and `JdbcExerciseImageRepository`.
- [x] 1.5 GREEN: `JdbcExerciseMediaReferences` = exercise UNION exercise_image; replaced images reaped.
- [x] 1.6 Verify V1-V15 checksums unchanged.

## PR 2: Contract and endpoints

- [x] 2.1 FIRST: run oasdiff on `maxLength` 1000->2000 (request and response schemas); if `ExerciseTranslation` is flagged, split `ExerciseTranslationInput`.
- [x] 2.2 RED: integration tests for permissions (SUPERADMIN, GYM_ADMIN, global 403, cross-gym 404, trainer/member 403) and 400 cases (type, foreign, not-ready, 4 images, duplicate).
- [x] 2.3 GREEN: OpenAPI `ExerciseImage`, `ReplaceExerciseImagesRequest`, `images[]`, both PUT endpoints.
- [x] 2.4 GREEN: `requireExerciseImage`, `replaceImages` in both Manage use cases with `exercises.lock(id)`.
  Note: `requireExerciseImage` also validates `content_type` against `ExerciseGallery.IMAGE_TYPES`; the V16 policy only checks that media and exercise share a scope.
- [x] 2.5 GREEN: `MediaReader.signedGetUrls(ids)`; `images[]` ordered, `[]` when empty, null URLs omitted.
- [x] 2.6 RED/GREEN: oasdiff passes in CI; read-model tests.

## PR 3: Description migration

- [x] 3.1 Write 60 original descriptions (20 global exercises x es/en/pt-BR, <=200 words, plain paragraphs: starting position, execution, breathing, common mistakes, muscles worked). Original, research-informed, never copied.
- [x] 3.2 RED: tests that V{B} skips edited rows, rewrites only guarded matches, and reports the unmatched count.
- [x] 3.3 RED: test that every text is <=200 words, <=2000 chars, with no markup.
- [x] 3.4 GREEN: `V{B}` (lift FORCE RLS, temp table, guarded UPDATE, NOTICE).

## PR 4: Import command and runbook

- [x] 4.1 RED: unit tests for manifest parsing and validation (magic bytes, 5MB, en-name match).
- [x] 4.2 RED: integration tests (fake `ObjectStorage`, fixture PNGs): dry-run writes nothing, rerun is a no-op, `--replace`, validation failure exit 1, partial recovery.
- [x] 4.3 GREEN: `ObjectStorage.put`, `media.api.MediaImporter`.
- [x] 4.4 GREEN: `ExerciseImageImportRunner`, flag handling in main, `manifest.json`.
- [x] 4.5 Runbook: section "Import the exercise images" in `infra/DEPLOY.md`.
- [x] 4.6 Operator step (separate, after the 60 PNGs exist): prod `--dry-run`, then real run. Done 2026-12-08: dry run 20 WOULD_IMPORT, real run 20 IMPORTED (main 1339b20).

## PR 5: Web

- [x] 5.1 RED: Vitest tests for `ExerciseCarousel` (swipe, buttons, keys, live text, no autoplay, hidden when empty, localized alt).
- [x] 5.2 GREEN: `ExerciseCarousel`, `ExerciseThumbnail`, `ExerciseDescription`.
- [x] 5.3 RED/GREEN: `ExerciseGalleryEditor` (3 slots, reorder, remove, save) and 2000 counter.
- [x] 5.4 Wire into `ExercisesPage`, `ExerciseDetailPage`, `PlatformExerciseItem`; regenerate orval.

## PR 6: Android

- [x] 6.1 RED: `CatalogRepository.exercise(id)` tests with MockWebServer (404 -> NotFound).
- [x] 6.2 RED/GREEN: `ExerciseDetailViewModel` tests (open, close, refreshOnce).
- [x] 6.3 GREEN: `ExerciseDetailScreen` (pager, buttons, step text, dots, semantics, paragraphs).
- [x] 6.4 Wire overlay and BackHandler in `TrainingScreen`, `MyProgramsScreen`, `MemberDetailScreen`; thumbnail in list.
