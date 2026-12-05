# Proposal: Gym SaaS MVP

## Intent

Gyms (Brazil, Peru, SMB) have no simple multi-tenant tool where a superadmin sells gym accounts, gym admins provision trainers and members without email, trainers assign programs, and members log workouts and see executed-vs-planned progress. Prototypes cover only the member Android flow; web panels, tenancy, expiry blocking, branding and i18n are missing. Success = one gym can be onboarded end to end and its members train from Android with progress tracked.

## Scope

### In Scope
- Superadmin web: gym CRUD, activation, validity, expiring-soon dashboard
- Gym admin web: branding (logo), trainers/members, membership validity, password regeneration, custom exercises, programs
- Android (member + trainer): login, active program, workout logging, progress %, body data, photos
- Clerk auth with gym code + username; backend-provisioned accounts
- Global + per-gym exercise catalog with videos
- i18n es / en / pt-BR per gym; PostHog on Android

### Out of Scope
- Payments, member self-signup, notifications, offline mode
- Streaks, session/rest timers, per-set kg logging, time-based exercises
- Clerk Organizations, role switching, iOS

## Capabilities

### New Capabilities
- `tenant-management`: gyms lifecycle, validity, timezone, language, branding
- `identity-access`: Clerk login, local user mapping, roles, tenant/expiry enforcement
- `account-provisioning`: Clerk user creation, generated passwords, reset, must-change-password
- `superadmin-dashboard`: gym metrics, expiring-soon (15 days)
- `exercise-catalog`: global translated catalog + gym custom exercises/videos
- `training-programs`: programs, days, exercises; trainer-assigned and self-created; active program
- `workout-tracking`: logging completed planned exercises
- `progress-metrics`: executed vs planned on active program, week/month in gym timezone
- `body-tracking`: body measurements and private photos
- `localization`: es / en / pt-BR across web and Android

### Modified Capabilities
None (greenfield).

## Approach

- Backend: Kotlin + Spring Boot modular monolith (hexagonal), PostgreSQL shared schema with `gym_id` + Hibernate filter; Flyway; S3-compatible storage (R2/MinIO) via presigned URLs; Docker Compose on Ubuntu VM.
- Auth: Clerk session JWT verified via JWKS (Spring OAuth2 resource server). Clerk username = `{gymCode}_{username}`; local DB owns role and `gym_id`. Per-request filter blocks inactive/expired gyms; expired members get read-only.
- Web: React + Vite + Tailwind + Clerk. Android: Kotlin + Compose + Clerk Android SDK + PostHog.
- Progress: `pct = min(100, executed / planned)`; planned from active program schedule over period.
- Backend stack: DECIDED (closes config rule open question).

## Delivery Plan (feature-branch-chain, tracker `feat/gym-saas-mvp`)

| # | Slice | # | Slice |
|---|-------|---|-------|
| 1 | Repo scaffold, Compose (Postgres, MinIO), CI | 11 | Programs API (assign, self-created, active) |
| 2 | Tenancy core: gyms, `gym_id` filter, Flyway | 12 | Web: catalog + program management |
| 3 | Clerk JWKS + local user mapping + tenant/expiry enforcement | 13 | Workout logging + progress API |
| 4 | Account provisioning via Clerk Backend API | 14 | Body data + photos API (privacy, deletion) |
| 5 | Superadmin API + expiring dashboard | 15 | Android foundation: Clerk, PostHog, i18n, branding |
| 6 | Web foundation: Clerk login, i18n, role routing | 16 | Android member: home, active program, logging, progress |
| 7 | Superadmin web panel | 17 | Android member: body data, photos, own programs |
| 8 | Gym admin API: branding, users, validity | 18 | Android trainer: members, assign programs, progress |
| 9 | Gym admin web panel | 19 | Hardening: expiry UX, deletion, VM deploy, smoke tests |
| 10 | Exercise catalog API (global + custom, videos) | | |

## Assumptions (user may override)

- Inactive/expired gym blocks all its users; expired member = read-only + renewal banner.
- Expiring threshold 15 days (constant). One role per user; trainers on Android, admin also on web.
- Resets: gym admin for trainers/members, superadmin for gym admins.
- Gym language applies to its users; custom exercises single-language.
- Photos/body data visible to member, their trainer, gym admin; deleted with member.
- Week Mon-Sun, calendar month, gym timezone.

## Affected Areas

| Area | Impact | Description |
|------|--------|-------------|
| `backend/` | New | Spring Boot monolith |
| `web/` | New | React admin panels |
| `android/` | New | Compose app |
| `infra/` | New | Docker Compose, deploy |
| `proto/` | Unchanged | Reference only |

## Risks

| Risk | Likelihood | Mitigation |
|------|------------|------------|
| Clerk US hosting vs LGPD / Peru law | Med | DPA review, minimal PII in Clerk |
| Clerk MAU cost grows with members | Med | Monitor; auth behind port for swap |
| Tenant data leak | Med | Filter + integration tests per slice |
| Generated passwords rejected (breached/min 8) | Low | Strong generator + retry |

## Rollback Plan

Greenfield: each slice is a PR into `feat/gym-saas-mvp`; revert the slice PR. Main untouched until tracker merges. Clerk users created in dev instance only until slice 19.

## Dependencies

- Clerk account (dev + prod instances), S3-compatible bucket, Ubuntu VM, PostHog project.

## Success Criteria

- [ ] Superadmin creates gym; gym admin logs in with gym code + username
- [ ] Inactive/expired gym users are blocked on every request
- [ ] Member logs workout on Android; progress % matches formula
- [ ] No cross-gym data access in tenant isolation tests
- [ ] UI available in es / en / pt-BR
