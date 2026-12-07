# Design: Gym SaaS MVP

One Kotlin/Spring Boot modular monolith (hexagonal modules per business context) behind an OpenAPI-first contract, serving one React web app (superadmin + gym admin) and one Android app (member + trainer). Clerk authenticates; our Postgres decides who you are, which gym you belong to and whether you may act. Tenant isolation is enforced twice: in the application (Hibernate `@TenantId`) and in the database (Postgres RLS).

> Size note: this design exceeds the 800-word skill budget on purpose; the orchestrator asked for module map, data model, API, four sequence diagrams, ADRs, testing and layout. Every section is a table or diagram to keep it scannable.

## Quick path for reviewers

1. Read **Architecture Decisions** (ADR table) - every later section follows from it.
2. Read **Request authorization** sequence - it is the security core.
3. Read **Data model** constraints - composite FKs + RLS are the isolation backbone.
4. Skim **Progress metrics** - it relies on `program_day.weekday` (confirmed) and `workout_session.scheduled_date`.

## Architecture Decisions

| # | Decision | Choice | Rejected | Rationale |
|---|----------|--------|----------|-----------|
| D1 | Module boundaries | **Spring Modulith** for inter-module rules (`ApplicationModules.verify()`, `@NamedInterface` `api` packages, events) + **ArchUnit** for intra-module hexagonal rules (`..domain..` must not import `org.springframework..`, `jakarta.persistence..`, `org.hibernate..`) | ArchUnit only; Gradle multi-module per context | Modulith gives module verification, event publication registry and generated docs for free; ArchUnit covers the layer rule Modulith does not. Gradle multi-module adds build cost a solo dev does not need yet; packages can be extracted later. |
| D2 | Tenant isolation | App-level Hibernate 6 `@TenantId` discriminator + **Postgres RLS** as defence in depth; composite FKs `(gym_id, id)` | `@Filter` only; schema-per-tenant; RLS only | `@Filter` is not applied to `find()`/direct loads; `@TenantId` sets and filters `gym_id` automatically. RLS fails closed if any path bypasses Hibernate (native SQL, progress queries). Schema-per-tenant is overkill for SMB scale. |
| D3 | RLS with pooled connections | Custom `TenantJpaTransactionManager.doBegin()` runs `select set_config('app.gym_id', ?, true)` and `set_config('app.role', ?, true)` (transaction-local, equivalent to `SET LOCAL`) | Session-level `SET` on checkout; per-tenant DB users | Session-level settings leak across pooled connections if a reset is missed. Transaction-local settings die with the transaction. Consequence: **every DB access must run inside a transaction** (`spring.jpa.open-in-view=false`, use cases `@Transactional`); a non-transactional read sees zero rows (fail closed). |
| D4 | Persistence | Spring Data JPA entities in `adapter/out/persistence`, mapped to pure domain models; native SQL read models for aggregates | jOOQ; JPA entities as domain | Keeps domain framework-free (D1) while using the most common Spring stack; aggregates (progress, dashboard) need SQL anyway. |
| D5 | Authentication | Spring Security OAuth2 resource server; JWKS `{CLERK_FRONTEND_API}/.well-known/jwks.json`; validate `iss`, `exp`/`nbf`, and `azp` when present against `CLERK_ALLOWED_PARTIES` | Custom session claims carrying role/gym | Local DB is the source of truth (product decision). Claims would go stale on role/gym changes; Clerk tokens live ~60 s so JWKS validation is cheap. **Note (security review):** the decoder also requires `exp`, `iat` and `sub`, rejects `sts = pending`, pins RS256, and matches `iss` exactly (no trailing-slash normalisation of the token side). An **absent `azp` is accepted** by design (Clerk omits it for some token types; JWT templates are signed by the same key and issuer and can carry a different or no `azp`), so `azp` is a defence-in-depth check, not the gate. **The real gate is the `sub` -> local `app_user` lookup**: a valid Clerk token whose `sub` has no active local user is refused (403). The JWKS is fetched with timeouts of at most 10 s (default 2 s), cached (default 5 min, bounds 30 s to 1 h) and refreshed ahead of expiry; refetches for an unknown `kid` are throttled to one window per interval (default 30 s, minimum 5 s) while a TTL refresh is never throttled, and the last good key set is served for up to 1 h if Clerk is down, so a forged `kid` flood can neither starve a key rotation (a new key is usable within one interval) nor break known keys. A key set that cannot be obtained (outage or throttled refetch) is **503 `SERVICE_UNAVAILABLE` with `Retry-After`**, not 401; genuinely bad tokens stay 401. `CLERK_ALLOWED_PARTIES` entries must be `scheme://host[:port]` origins (https unless `clerk.allow-insecure-issuer`, which logs a startup warning and is for tests only). CORS allows only the `CLERK_ALLOWED_PARTIES` origins, without credentials. |
| D6 | Authorization context | `PrincipalResolutionFilter` after JWT auth: `sub` -> local user + gym snapshot via Caffeine cache (TTL 60 s, evicted on `GymStatusChanged` / `UserChanged` events) | DB hit per request; Redis | Single VM, single instance: local cache is enough. Worst-case staleness 60 s on deactivation, documented. |
| D7 | Inactive/expired gym | Backend rejects per request (`403 GYM_INACTIVE` / `GYM_EXPIRED`); **no Clerk ban** in MVP; optional session revoke on deactivation | Ban all gym users in Clerk | Ban needs N API calls and an unban fan-out on reactivation, and gives clients a generic Clerk error. Backend codes let clients render a proper blocked screen. |
| D8 | Clerk/DB consistency | Local-first: insert `app_user` `PENDING` -> Clerk `createUser` with `external_id = app_user.id` -> mark `ACTIVE`; compensation on failure; reconciler job for stuck `PENDING`; `Idempotency-Key` header | Clerk-first then insert; Clerk webhooks as source | Local row first gives a stable id to correlate (`external_id`) and to reconcile after crashes. Webhooks add an inbound endpoint and ordering issues for no MVP benefit. |
| D9 | Password changes | All password writes go through backend -> Clerk `updateUser(password)`; backend owns `must_change_password` | Client-side Clerk `updatePassword` | The flag lives in our DB; one code path keeps flag and Clerk password consistent. Every password write (admin reset and own change) sends `sign_out_of_other_sessions: true` in the same `PATCH /v1/users/{id}`, so all of the user's sessions end atomically with the password update; there is no separate list-and-revoke step. An own change must also send the current password, verified through `POST /v1/users/{id}/verify_password` before the update (400/422 from Clerk = mismatch, anything else = 503). The flag is cleared only if `app_user.version` is unchanged since it was read before the Clerk call (fenced update); every reset advances the version before and after its Clerk call, so a racing own change keeps the flag set and answers 409. |
| D10 | Superadmin login | Reserved gym code `platform`; Clerk username `platform_{username}`; `app_user.gym_id = NULL`, role `SUPERADMIN`; bootstrapped by CLI command from env | Separate login form; email login | Same two-field login everywhere; reserved codes blocked for gyms. |
| D11 | Gym code | Immutable, `^[a-z0-9]{3,20}$` (no `_`, so `{gymCode}_{username}` splits unambiguously); username `^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$` (lowercase letters, digits and inner hyphens; no dot because Clerk answers 422 `form_username_invalid_character`, verified on the dev instance; no leading or trailing hyphen, a product choice) | Mutable code | Code is baked into Clerk usernames; renaming would require rewriting every user. |
| D12 | Media | Private S3-compatible bucket (MinIO dev, R2 prod), server-generated keys, presigned PUT (5 min) + complete step, presigned GET (10 min) in DTOs | Proxy uploads through backend; public bucket | Keeps large videos off the JVM; private bucket + short-lived URLs satisfy photo privacy. |
| D13 | API contract | OpenAPI 3.1 in `contracts/`; backend implements generated Spring interfaces (`interfaceOnly`); Android: openapi-generator `kotlin` `jvm-retrofit2` + kotlinx.serialization; web: **orval** (TanStack Query hooks); errors RFC 9457 `application/problem+json` with stable `code` | Code-first (springdoc) | Three consumers; the contract must lead. Generated server interfaces make drift a compile error. |
| D14 | Web shape | **One** React app, role-based lazy route trees `/platform/*` (SUPERADMIN) and `/admin/*` (GYM_ADMIN) | Two apps | Shared auth, i18n, tokens, generated client and one deploy. Lazy chunks keep bundles separate. |
| D15 | Progress computation | Pure domain `ProgressCalculator` + `PeriodResolver`; counts from SQL read model; `program_day.weekday` (ISO 1-7) defines the schedule; counts aggregate by `workout_session.scheduled_date` | Pure SQL; fractional weekly quota | Domain function is unit-testable for timezone/period edges; weekday mapping is also required for "today's workout" on the home screen. |
| D17 | Stack baseline (changed from original design) | **Spring Boot 4.2.x**, Kotlin 2.4, Spring Modulith 2.2, Jackson 3 (`tools.jackson` packages), modular starters (`spring-boot-starter-webmvc`, `-flyway`, `-data-jpa`) | Spring Boot 3 | Spring Initializr default at implementation time; Boot 3 is nearer end of support. Consequence: Jackson 3 package names and Boot 4 starter naming apply to all later code and snippets. |
| D16 | Workout date | Session has `scheduled_date` (plan date fulfilled) and `performed_on` (server-set, gym tz, never client-supplied). Members log today's scheduled day, plus a make-up of yesterday's missed scheduled day; client sends only `scheduled_date`, server validates it is today or yesterday | Client-sent `performed_on`; `makeUp: true` flag; unlimited back-dating | Explicit `scheduled_date` is idempotent and unambiguous (weekday fixes the program day, so make-up is derived: `scheduled_date < performed_on`); a flag would add redundant state. Window of one day is a user decision. |

## Module map (backend)

Root package `com.stratai.gym.saas`. Each module: `api/` (named interface: ports, DTOs, events), `domain/` (pure Kotlin), `application/` (use cases, `@Transactional`), `adapter/in/web`, `adapter/out/{persistence,clerk,s3}`.

| Module | Capabilities | Owns tables | Depends on (via `api`) |
|--------|--------------|-------------|------------------------|
| `shared` | kernel: `GymId`, `UserId`, `TenantContext`, problem codes, `Clock` | - | - |
| `tenancy` | tenant-management, superadmin-dashboard, localization (gym language/timezone) | `gym` | `media` |
| `identity` | identity-access, account-provisioning | `app_user`, `member_profile` | `tenancy` |
| `media` | presign, complete, cleanup | `media_object` | - |
| `catalog` | exercise-catalog | `exercise`, `exercise_translation` | `media`, `identity` |
| `programs` | training-programs | `program`, `program_day`, `program_exercise` | `catalog`, `identity` |
| `training` | workout-tracking, progress-metrics | `workout_session`, `exercise_log` | `programs`, `identity`, `tenancy` |
| `body` | body-tracking | `progress_photo` | `media`, `identity` |

Cross-cutting authorization lives in `identity.api.AccessPolicy` (`canReadMember(principal, memberId)`: MEMBER self, TRAINER where `trainer_id = self`, GYM_ADMIN same gym). Events: `GymStatusChanged`, `UserChanged`, `MemberDeleted` (drives cascade of body/media deletion).

## Data model

All ids `uuid`; all timestamps `timestamptz` (UTC); every tenant table has `gym_id NOT NULL`, `unique (gym_id, id)`, RLS enabled + forced, and indexes lead with `gym_id`.

| Table | Key columns | Constraints / indexes |
|-------|-------------|-----------------------|
| `gym` | code, name, logo_media_id, language (`es`/`en`/`pt-BR`), timezone (IANA), status (`ACTIVE`/`INACTIVE`), valid_until `date`, version | `unique(code)`, check code regex + not reserved; idx `(status, valid_until)` for expiring dashboard |
| `app_user` | gym_id NULL, clerk_user_id NULL, username, display_name, role, status (`PENDING`/`ACTIVE`/`DISABLED`/`FAILED`), must_change_password | `unique(gym_id, username)`, `unique(clerk_user_id)`, check `(role='SUPERADMIN') = (gym_id IS NULL)` |
| `member_profile` | user_id PK, gym_id, trainer_id, membership_valid_until, height_cm, start/current/target_weight_kg `numeric(5,2)`, avatar_media_id, active_program_id, active_program_since `date` | composite FKs `(gym_id,user_id)`, `(gym_id,trainer_id)`, `(gym_id,active_program_id)`; idx `(gym_id, trainer_id)`. The FK only proves `trainer_id` is a same-gym user; that the user has role TRAINER is enforced by the use case that assigns a trainer (no trigger). Column ownership: two modules write this table and never the same column. `identity` owns `trainer_id`, `membership_valid_until`, `active_program_id`, `active_program_since`; `body` owns `height_cm`, `start/current/target_weight_kg`, `avatar_media_id` (its update names only those columns and is bound to the caller's gym). |
| `media_object` | gym_id NULL (global), storage_key, purpose, content_type, size_bytes, status (`PENDING`/`READY`), owner_user_id | `unique(storage_key)`; idx `(status, created_at)` for cleanup |
| `exercise` | gym_id NULL (global), muscle_group, equipment, media_id, media_type, archived_at | idx `(gym_id, muscle_group)` |
| `exercise_translation` | exercise_id, locale, name, description | PK `(exercise_id, locale)`; custom exercises have one row in gym language |
| `program` | gym_id, member_id, created_by, source (`TRAINER`/`SELF`), name, archived_at | FK `(gym_id, member_id)`; idx `(gym_id, member_id)` |
| `program_day` | gym_id, program_id, weekday `smallint 1..7`, label | `unique(program_id, weekday)` |
| `program_exercise` | gym_id, program_day_id, exercise_id, sets, reps, position, removed_at | `unique(program_day_id, position) where removed_at is null`; soft delete keeps log history |
| `workout_session` | gym_id, member_id, program_id, program_day_id, scheduled_date `date`, performed_on `date` (server-set, date of first log), attended `bool` | `unique(member_id, program_day_id, scheduled_date)`; check `performed_on - scheduled_date in (0,1)`; idx `(gym_id, member_id, scheduled_date)` |
| `exercise_log` | gym_id, session_id, program_exercise_id, completed_at | `unique(session_id, program_exercise_id)` |
| `progress_photo` | gym_id, member_id, media_id, taken_at, weight_kg NULL | idx `(gym_id, member_id, taken_at desc)` |

RLS policy (pattern): `USING (gym_id = nullif(current_setting('app.gym_id', true),'')::uuid OR current_setting('app.role', true) IN ('SUPERADMIN','SYSTEM'))`; `exercise`/`media_object` also allow `gym_id IS NULL` for `SELECT`. DB roles: `gym_owner` (Flyway, owns objects), `gym_app` (DML only, no `BYPASSRLS`). `SYSTEM` is used only by identity resolution and scheduled jobs.

## API resource overview

Tenant id is **never** accepted from clients on tenant routes; it comes from the principal.

| Area | Resources | Roles |
|------|-----------|-------|
| Session | `GET /me` (user, role, gym branding, language, flags), `POST /me/password` | all |
| Platform | `/platform/gyms` CRUD, `POST /platform/gyms/{id}:activate|:deactivate`, `POST /platform/gyms/{id}/admins`, `POST /platform/users/{id}/password-reset`, `GET /platform/dashboard` | SUPERADMIN |
| Gym admin | `PATCH /gym` (branding, language, timezone), `/users` (trainers, members) CRUD, `POST /users/{id}/password-reset`, `PUT /members/{id}/trainer`, `PUT /members/{id}/membership` | GYM_ADMIN |
| Catalog | `GET /exercises?muscleGroup&q`, `POST/PATCH/DELETE /exercises/{id}` (custom); `/platform/exercises` (global) | read all; write GYM_ADMIN / SUPERADMIN |
| Programs | `/members/{id}/programs` CRUD, `PUT /members/{id}/active-program` | MEMBER (own, SELF), TRAINER (assigned), GYM_ADMIN |
| Training | `GET /members/{id}/today` (today's day + pending make-up of yesterday), `PUT/DELETE /members/{id}/workouts/{scheduledDate}/exercises/{programExerciseId}`, `PUT /members/{id}/workouts/{scheduledDate}/attendance`; `scheduledDate` must be today or yesterday (gym tz), else 422 `LOG_DATE_NOT_ALLOWED`; `performed_on` is never accepted | MEMBER (write), TRAINER (read) |
| Progress | `GET /members/{id}/progress?period=WEEK|MONTH&date=YYYY-MM-DD`, `GET /trainer/members?include=monthlyProgress` | MEMBER, TRAINER, GYM_ADMIN |
| Body | `GET/PATCH /members/{id}/body`, `/members/{id}/photos` list/create/delete | MEMBER, TRAINER (read), GYM_ADMIN (read) |
| Media | `POST /media/uploads`, `POST /media/uploads/{id}:complete` | by purpose |

Platform notes: a SUPERADMIN may create a gym's `GYM_ADMIN` while the gym is `INACTIVE` (set up before activation, intended); its idempotency keys are stored as `platform:{key}` so they never collide with the gym's own (client key at most 246 characters). `GET /platform/dashboard` is a native-SQL read model in `tenancy` (`JdbcPlatformDashboardReader`), read-only and run as SUPERADMIN (privileged in RLS). It reads `app_user` for counts and admin logins, a table-level coupling only (no `identity` type is imported; ModularityTest holds) and no member column is selected. Gym counts use each gym's timezone (`today = (now at time zone gym.timezone)::date`): `active` = ACTIVE and `valid_until >= today` (so it includes the expiring ones), `expired` = ACTIVE and `valid_until < today`, `inactive` = INACTIVE, `expiringSoon` = ACTIVE and `valid_until` in `today..today+15`. User counts are ACTIVE accounts by role plus MEMBER counts per gym.

Error codes: `GYM_INACTIVE`, `GYM_EXPIRED`, `USER_DISABLED`, `PASSWORD_CHANGE_REQUIRED`, `MEMBERSHIP_EXPIRED` (non-GET blocked, read-only), `USERNAME_TAKEN`, `NOT_FOUND` (also returned for cross-tenant ids, never 403).

## Sequence diagrams

### Account provisioning (gym admin creates a member)

```mermaid
sequenceDiagram
  participant W as Web (GYM_ADMIN)
  participant API as identity.application
  participant DB as Postgres
  participant C as Clerk Backend API
  W->>API: POST /users {role:MEMBER, username} + Idempotency-Key
  API->>DB: tx1 insert app_user PENDING (unique gym_id+username)
  alt duplicate key with same Idempotency-Key
    API-->>W: 200 existing result (password not re-shown)
  end
  API->>API: generate password (16 chars, CSPRNG)
  API->>C: createUser(username={gymCode}_{username}, password, external_id=app_user.id)
  alt 422 breached/weak password
    API->>C: retry once with new password
  else 422 username exists
    API->>C: getUsers(external_id) -> link if ours, else mark FAILED, 409 USERNAME_TAKEN
  else 5xx / timeout
    API->>DB: mark FAILED (reconciler re-checks Clerk by external_id)
    API-->>W: 503 retryable
  end
  API->>DB: tx2 set clerk_user_id, status ACTIVE, must_change_password=true
  API-->>W: 201 {user, initialPassword} (shown once, never stored)
```

Reconciler (scheduled, `SYSTEM` role): `PENDING`/`FAILED` non-SUPERADMIN users older than `identity.provisioning.pending-timeout` -> take the user over (fence = bumped `version`), look up Clerk by `external_id`; found: link and activate (the password was never shown, so an admin resets it); none: delete the local row and its idempotency key, freeing the username. Bounded batch (`identity.reconciler.batch-size`), one failure does not stop the batch, a Clerk outage stops the run; every change publishes `UserChanged`. The Clerk lookups (by `external_id` and by username) never trust Clerk's filter: only a user whose own `external_id`/`username` equals the requested value counts, so an ignored filter cannot link a stranger. SUPERADMIN rows are skipped: the bootstrap command owns them.

Superadmin bootstrap: `java -jar app.jar --bootstrap-superadmin` with `SUPERADMIN_BOOTSTRAP_USERNAME` and `SUPERADMIN_BOOTSTRAP_DISPLAY_NAME` creates the first SUPERADMIN (Clerk `platform_{username}`, generated password printed to stdout once, `must_change_password`) and exits. The existence check and the insert run under `pg_advisory_xact_lock`, so concurrent runs create exactly one. Outcomes: created or an ACTIVE superadmin exists (exit 0); a PENDING/FAILED one younger than the pending timeout exists (prints "bootstrap in progress or failed; retry after <timeout>", exit 2, nothing changed); one older than the timeout is cleaned up first (Clerk user found by `external_id` and deleted, then the row) and the run proceeds. When Clerk already holds `platform_{username}` it is deleted and creation retried once, but only if it is tagged with a local user id that no longer exists and is linked to no local user; any other holder fails the run untouched. If deleting the Clerk user created by a failed run fails, the local row is kept as FAILED and the error tells the operator to rerun after the timeout.

### Login and request authorization

```mermaid
sequenceDiagram
  participant A as Android/Web
  participant CK as Clerk Frontend API
  participant F as Spring Security chain
  participant P as PrincipalResolutionFilter
  participant Cache as Caffeine
  participant UC as Use case (@Transactional)
  A->>CK: signIn(identifier={gymCode}_{username}, password)
  CK-->>A: session; getToken() -> JWT (~60 s)
  A->>F: GET /me  Authorization: Bearer JWT
  F->>F: verify signature (JWKS, cached), iss, exp, azp
  F->>P: sub = clerk_user_id
  P->>Cache: principal(sub)
  alt miss
    P->>UC: load user + gym snapshot (app.role=SYSTEM, read-only tx)
  end
  P->>P: user ACTIVE? gym ACTIVE? valid_until >= today(gym tz)?
  alt blocked
    P-->>A: 403 problem {code: GYM_INACTIVE|GYM_EXPIRED|USER_DISABLED}
  end
  P->>P: must_change_password and path not in allowlist -> 403 PASSWORD_CHANGE_REQUIRED
  P->>P: member expired and method != GET -> 403 MEMBERSHIP_EXPIRED
  P->>UC: TenantContext(gymId, userId, role)
  UC->>UC: TenantJpaTransactionManager.doBegin: set_config('app.gym_id', gymId, true)
  UC-->>A: 200
```

### Media upload via presigned URL

```mermaid
sequenceDiagram
  participant A as Client
  participant API as media.application
  participant S3 as R2/MinIO
  A->>API: POST /media/uploads {purpose: PROGRESS_PHOTO, contentType, sizeBytes}
  API->>API: validate purpose/role, type allowlist, size (image 10 MB, video 100 MB)
  API->>API: key = gym/{gymId}/{purpose}/{uuid} (global/exercises/{uuid} for SUPERADMIN)
  API-->>A: {uploadId, putUrl (5 min), headers}
  A->>S3: PUT object
  A->>API: POST /media/uploads/{id}:complete
  API->>S3: HEAD key (size, content-type)
  API->>API: media_object READY
  A->>API: POST /members/{id}/photos {mediaId, takenAt, weightKg}
  Note over API: reads embed GET URLs (10 min); cleanup job deletes PENDING > 24 h
```

### Progress computation

```mermaid
sequenceDiagram
  participant A as Android
  participant UC as training.application
  participant PR as PeriodResolver (domain)
  participant Q as ProgressReadModel (SQL)
  participant PC as ProgressCalculator (domain)
  A->>UC: GET /members/{id}/progress?period=WEEK&date=2026-12-05
  UC->>UC: AccessPolicy.canReadMember
  UC->>PR: resolve(WEEK, date ?: today(gym tz)) -> [Mon, Sun]
  UC->>Q: active program schedule {weekday -> exercise count}, active_program_since
  UC->>Q: executed = count(exercise_log x session) with scheduled_date in [from,to] for active program
  UC->>Q: attendedDays = distinct scheduled_date of sessions with attended or >= 1 log
  UC->>PC: compute(schedule, since, period, executed, attendedDays)
  PC-->>UC: planned, executed, percent, plannedDays, attendedDays
  UC-->>A: ProgressDto
```

Rules: make-ups are attributed to `scheduled_date`, never `performed_on`; `planned = Σ dates d in [max(from, since), to] of exercises scheduled on weekday(d)` (non-removed rows); `percent = min(100, floor(executed*100/planned))`; `planned = 0` -> `state = NO_ACTIVE_PROGRAM` or `NOTHING_PLANNED`. Week Mon-Sun, calendar month, both in gym timezone; dates are stored as `date` so no DST arithmetic is needed.

```kotlin
data class ProgressDto(
  val period: PeriodDto,           // kind, from, to, timezone
  val program: ProgramRefDto?,     // null when no active program
  val state: ProgressState,        // OK | NO_ACTIVE_PROGRAM | NOTHING_PLANNED
  val planned: Int, val executed: Int, val percent: Int,
  val plannedDays: Int, val attendedDays: Int,
)
```

## Clients

| Concern | Web (`web/`) | Android (`android/`) |
|---------|--------------|----------------------|
| Stack | React + Vite + TS + Tailwind (prototype tokens in `tailwind.config.ts`), TanStack Query via orval, React Router lazy routes | Compose + Material 3 theme from prototype tokens, Hilt, Retrofit/OkHttp (generated), MVVM + unidirectional state |
| Auth | Clerk React; custom two-field form composes identifier; token via `getToken()` in fetch mutator | `Clerk.auth.signInWithPassword { identifier; password }`; OkHttp interceptor adds `Clerk.auth.getToken()`; 403 codes route to blocked / change-password screens |
| i18n | react-i18next, `es`, `en`, `pt-BR` JSON; locale from `/me` gym language | string resources `values-es`, `values-en`, `values-pt-rBR`; `AppCompatDelegate.setApplicationLocales` from `/me` |
| Branding | gym name/logo in admin header | logo + gym name from `/me`; colors fixed to prototype tokens |
| Analytics | - | PostHog: `identify(localUserId)`, `group("gym", gymId)`, no username/PII in properties |
| Modules | `src/features/{platform,admin,auth}`, `src/shared` | `:app`, `:core:{network,auth,designsystem,i18n,analytics}`, `:feature:{home,training,progress,body,profile,trainer}` |

Android image caching must key on `mediaId`, not the signed URL (URLs change every fetch).

## Repo layout and file changes

| Path | Action | Description |
|------|--------|-------------|
| `contracts/openapi/openapi.yaml` (+ `paths/`, `schemas/`) | Create | Single source of the API |
| `backend/build.gradle.kts`, `settings.gradle.kts` | Create | Spring Boot 4 (4.2.x), Kotlin 2.4, Modulith, openapi-generator, Testcontainers |
| `backend/src/main/kotlin/com/stratai/gym/saas/{shared,tenancy,identity,media,catalog,programs,training,body}/` | Create | Modules per map above |
| `backend/src/main/resources/db/migration/V*__*.sql` | Create | Flyway: roles, tables, RLS policies, seed global catalog |
| `backend/src/test/kotlin/com/stratai/gym/saas/architecture/` | Create | Modulith verify + ArchUnit rules |
| `web/` | Create | Vite app, `orval.config.ts`, `src/i18n/{es,en,pt-BR}.json` |
| `android/` | Create | Gradle multi-module app, generated client module |
| `infra/docker-compose.yml`, `infra/compose.prod.yml`, `infra/Caddyfile`, `infra/.env.example` | Create | Postgres, MinIO, backend, Caddy (TLS + web static); secrets via env only |
| `.github/workflows/{backend,web,android,contracts}.yml` | Create | Build, test, client generation, `oasdiff` breaking-change check |
| `proto/` | Unchanged | Visual reference |

Key env vars: `CLERK_FRONTEND_API`, `CLERK_SECRET_KEY`, `CLERK_ALLOWED_PARTIES`, `DB_URL`, `DB_APP_USER/PASSWORD`, `DB_OWNER_USER/PASSWORD`, `S3_ENDPOINT/BUCKET/ACCESS_KEY/SECRET_KEY`, `POSTHOG_API_KEY` (Android build config), `SUPERADMIN_BOOTSTRAP_*`.

## Testing strategy

| Layer | What | Approach |
|-------|------|----------|
| Domain unit | ProgressCalculator, PeriodResolver (month/week edges, activation mid-period, gym tz vs UTC at midnight), password generator, gym code/username rules, AccessPolicy | JUnit 5, fixed `Clock`, no Spring context |
| Architecture | Module cycles/boundaries, domain purity | `ApplicationModules.verify()`, ArchUnit |
| Adapters | JPA repositories, Flyway migrations, RLS policies, S3 presign/HEAD | Testcontainers Postgres + MinIO, runs as `gym_app` role |
| Tenant isolation | Two seeded gyms; every tenant operation with gym A principal against gym B ids -> 404; raw SQL as `gym_app` without `app.gym_id` -> 0 rows | Parameterized suite driven by the OpenAPI operation list; **fails if a new operation has no isolation case** |
| Auth | JWT validation, blocked gym/user codes, must-change-password allowlist, read-only member | Locally signed RSA JWTs + WireMock JWKS; WireMock Clerk Backend API (provisioning failures, 422, timeouts, reconciler) |
| Contract | Responses match spec; clients compile; no breaking changes | Atlassian swagger-request-validator in MockMvc; generate Kotlin/TS clients in CI; `oasdiff` |
| Web | Components, route guards, i18n keys present | Vitest + Testing Library + MSW |
| Android | ViewModels, interceptor error routing, key screens | JUnit + Turbine, MockWebServer, Compose UI tests |
| E2E smoke | Onboard gym -> admin login -> create member -> member logs -> progress | Slice 19: Playwright (web) against compose stack with Clerk dev instance testing tokens |

`strict_tdd` stays false until slice 1 scaffolds runners; update `openspec/config.yaml` test commands then.

## Migration / Rollout

Greenfield, no data migration. Flyway owns schema from V1. Clerk dev instance until slice 19; prod instance + R2 bucket configured at deploy. Global catalog seeded by migration.

Constraint migrations on a populated table: V15 (username rule) adds its check `NOT VALID` and validates it in the same file. Flyway runs a file in one transaction, so the `ACCESS EXCLUSIVE` lock taken by the `ALTER TABLE` is held until the end of that transaction, `VALIDATE` included; the split only pays off when the two steps are separate transactions. That is harmless on the near-empty table V15 ran on. A future constraint migration on a large table must put `-- flyway:executeInTransaction=false` at the top of the file, or ship the `ADD ... NOT VALID` and the `VALIDATE CONSTRAINT` as two migrations. V15 itself is applied and must not be edited (its checksum is recorded).

## Open Questions

- [x] Spec alignment: `program_day.weekday` (fixed weekday per program day) replaces free "Day 1..N" ordering - confirmed by the user; specs updated (distinct weekdays, count equals `days_per_week`).
- [x] Final Kotlin root package / Android `applicationId`: `com.stratai.gym.saas`.
- [ ] Clerk instance username rules (length/charset) must be configured to accept `{gymCode}_{username}` (up to 47 chars).

## Risks

| Risk | Mitigation |
|------|-----------|
| RLS requires a transaction on every DB path; non-transactional code silently returns nothing | Fail-closed is intended; ArchUnit rule: web adapters call only `@Transactional` use cases; isolation suite |
| `@TenantId` coverage of all load paths unverified | RLS backstop + explicit `findById` cross-tenant tests |
| 60 s cache staleness after deactivation | Event-driven eviction; documented SLA |
| Clerk outage blocks all logins | Accepted for MVP; auth behind `identity` port for future swap |
| Provisioning partial failures | Local-first + `external_id` + reconciler + idempotency |
| Clerk MAU cost and LGPD/Peru residency | Only composed username + password in Clerk; no email/PII |
| Trainer list with monthly % is N computations | Single grouped SQL in read model; acceptable at SMB scale |
