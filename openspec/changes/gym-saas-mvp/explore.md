# Exploration: gym-saas-mvp

> Full exploration report (engram `sdd/gym-saas-mvp/explore`, obs #299, holds a summary only).
> Superseded by later user decisions: authentication uses **Clerk** (not own JWT). See `proposal.md` and engram `sdd/gym-saas-mvp/product-decisions`.

## 1. Prototype analysis

### Design system (identical across all 9 files)

- Tailwind config with Material 3 style tokens; light theme only (`darkMode: 'class'` configured, unused).
- Colors: primary `#A33900` (burnt orange), brand-orange `#EA580C`, brand-teal `#0D9488`, secondary `#006A61`, tertiary `#005DA8`, error `#BA1A1A`, surface `#F9F9F9`, primary-tint `#FFEDE7`.
- Fonts: Barlow Condensed (headline/display), Lexend (body/title/label), Spline Sans Mono (numbers).
- Radii: sm 8, default/md 16, lg 24, xl 28, full pill.
- Spacing: gutters 4/8/16/24/32; page margin 16.
- Icons: Material Symbols Outlined. Transitions 120/220/150 ms.
- Layout: `max-w-md` mobile column, 4-item bottom nav (Inicio, Entrenar, Avance, Perfil).
- Brand "PulseFit / Gimnasio Central" is hardcoded → must become per-gym branding (logo, gym name).
- CDN Tailwind and Stitch image URLs are reference only; not usable in Compose.

### Screens

| # | Prototype | Purpose and data | Actions / notes |
|---|---|---|---|
| 1 | `bienvenida_e_inicio_de_sesi_n` | Login: role toggle "Soy Alumno / Soy Profesor", email + password, show/hide, forgot password, footer "Acceso con membresía activa". | Uses EMAIL (requirement: gym code + username). Role toggle must go; role comes from the account. |
| 2 | `inicio_dashboard` | Greeting, streak chip, monthly and weekly progress rings (47/60, 12/16 exercises, % and ratio), weekly attendance strip Mon–Sun, "Hoy te toca" checklist with sets × reps, weight snapshot, links to videos and photos. | Check off today's exercises updates rings. Goals are hardcoded. Secondary metric "3 de 4 días asistidos". |
| 3 | `entrenar_rutinas_y_videos` | Tabs "Del Profesor" / "Mi Programa". "Asistí hoy" toggle, day chips ("Día 1 · Pecho"), exercise cards with checkbox, sets × reps · rest, video button. Own program list with "Propio" badge and Add. | Video modal: animation, reps, technique tip. Attendance toggle separate from exercise checkboxes. |
| 4 | `sesi_n_activa_de_entrenamiento` | Active workout: session timer, current exercise video, per-set kg × reps tracker, rest countdown, Finish. | Not in requirements → deferred (timers, per-set kg). |
| 5 | `crear_programa_personalizado` | Member builds own program: name, days/week stepper (1–7), per-day chips, exercise rows (sets, reps or time, rest), "Ver biblioteca". | Time-based exercise (plank 45 s) not in requirements. |
| 6 | `biblioteca_de_ejercicios_y_videos` | Exercise catalog: search, muscle-group chips (Pecho, Pierna, Espalda, Hombros), cards with image/video, equipment, duration, group badge. | Header "del gimnasio" → global + per-gym catalog (decided). |
| 7 | `avance_fotos_y_peso` | Weight card (current, target, height), progress bar from start weight, "Subir foto de avance", gallery with date, time, weight. | Each photo carries a weight snapshot. |
| 8 | `perfil_y_suscripci_n` | Avatar + change photo, name, email, phone, membership card (plan "Black Anual", Activa, valid until, days left), body data (height, current/target weight, member ID, assigned trainer). | Plan name and member ID not in requirements (optional fields). |
| 9 | `profesor_asignar_rutinas` | Trainer panel: "Tus alumnos (3)" chips with monthly %, routine builder for selected student (days/week stepper, day chips, exercise list, add exercise, "Guardar y asignar"). | Trainer is a mode inside the member app via swap button → replaced by one role per account. Hardcoded exercises; needs catalog picker. |

### Requirement → prototype mapping

| Requirement | Prototype |
|---|---|
| Personal data, photo, subscription and validity, height, current/target weight | 8, 7 |
| Trainer-assigned program | 3, 9 |
| Self-created program | 5, 3 |
| Days/week, exercises/day, sets and reps | 5, 9 |
| Exercise videos / animations | 6, 3, 4 |
| Mark training day and executed exercises | 2, 3 |
| Monthly and weekly executed vs planned dashboard | 2 |
| Progress photos with date/time | 7 |
| Trainer assigns programs | 9 |
| Login | 1 |

### Requirements with NO prototype

- Superadmin web: gym CRUD, activate/deactivate, dashboard (gym count, validity, about to expire, member count), gym list with logo and admin.
- Gym admin web: logo upload, language selector, trainer CRUD, member CRUD with auto-generated password, member-to-trainer assignment, membership validity.
- Exercise catalog and video management (global by superadmin, custom by gym).
- i18n (es, en, pt-BR) and per-gym branding in Android.
- Expired / deactivated gym states and member-expired experience.
- Password change and reset for admin-created credentials.
- Desktop web design (reuse tokens).

### Prototype elements NOT in requirements (deferred unless noted)

Streak, session timer, rest timer, per-set kg logging, rest seconds, time-based exercises, technique tips, plan name and member ID (optional fields), phone/email contact (optional), weight history, role-swap UX, email "forgot password".

## 2. First-cut domain model

Roles: SUPERADMIN (no gym), GYM_ADMIN, TRAINER, MEMBER.

- `Gym` (tenant): id, code (login slug), name, logo_url, language (es | en | pt-BR), timezone, status (ACTIVE | INACTIVE), valid_until, created_at.
- `User`: id, gym_id (null for SUPERADMIN), clerk_user_id, role, username, display_name, must_change_password, active, created_at. Username unique per gym.
- `MemberProfile`: user_id, trainer_id, photo_url, height_cm, current_weight_kg, target_weight_kg, membership_valid_until, active_program_id, plan_name (optional), phone (optional).
- `Exercise`: id, gym_id (null = global), name (+ translations for global), muscle_group, equipment, media_url, media_type (VIDEO | ANIMATION | IMAGE), description.
- `Program`: id, gym_id, member_id, created_by_user_id, source (TRAINER | SELF), name, days_per_week, active.
- `ProgramDay`: id, program_id, day_index (1..7), label.
- `ProgramExercise`: id, program_day_id, exercise_id, sets, reps, position.
- `WorkoutSession` (attendance): id, member_id, program_id, program_day_id, date; unique (member_id, date, program_day_id).
- `ExerciseLog`: id, session_id, program_exercise_id, completed_at.
- `ProgressPhoto`: id, member_id, photo_url, taken_at (timestamptz), weight_kg (optional).

Tenant scoping: every table except `Gym` and global `Exercise` rows carries `gym_id`; all queries filter by the gym of the authenticated local user. Never accept a tenant id from the client on tenant-scoped endpoints.

### Invariants

1. Users of an INACTIVE or expired gym cannot use the system (enforced per request; SUPERADMIN exempt).
2. TRAINER reads/writes only members with `member.trainer_id = trainer.id`; GYM_ADMIN all members of own gym; MEMBER only own data.
3. A member has at most one trainer, from the same gym.
4. Only GYM_ADMIN creates TRAINER and MEMBER users; auto-generated password shown once, never stored in plain text; `must_change_password = true`.
5. Data of one gym is never readable from another. Media served via short-lived signed URLs with keys prefixed `gym/{gym_id}/`.
6. Member past membership validity: read-only with renewal banner.
7. Executed vs planned, period [from, to] in gym timezone (week Mon–Sun, calendar month), ACTIVE program only:
   - planned = Σ over dates in period of planned exercises scheduled that date by the active program's weekly schedule.
   - executed = count of distinct ExerciseLog rows in the period for that program's exercises.
   - pct = min(100, executed / planned × 100); planned = 0 → "no program" state.
   - Secondary metric: days attended / planned training days.
8. Plain passwords never leave the server except the one-time display at creation/reset.

## 3. Backend options (summary)

| Criterion | A) Kotlin + Spring Boot + Postgres | B) FastAPI + Postgres | C) Supabase / Firebase |
|---|---|---|---|
| Tenant isolation | Shared schema + gym_id, repository filter, optional RLS. Strong, testable. | Same with SQLAlchemy; easier to forget a filter. | DB-level RLS strong but hard to test; Firestore weak for relational data. |
| Auth with admin-created credentials | Full control. | Full control. | Email-centric; username login and tenant blocking need workarounds. |
| Aggregates | Easy (SQL). | Easy. | Supabase OK; Firestore poor. |
| Storage | S3-compatible presigned URLs. | Same. | Built in. |
| Testing | JUnit + Testcontainers. | pytest + Testcontainers. | Weakest. |
| Solo-dev speed | Medium. | High. | Highest early, friction later. |

Decision (user): **A + Clerk for authentication**.

## 4. Open questions — resolution status

| # | Question | Status |
|---|---|---|
| Q1 | Catalog ownership | Decided: global + per-gym |
| Q2 | Trainer web access | Assumed: trainers in Android; gym admin manages programs on web too |
| Q3 | Login identifier | Decided: gym code + username |
| Q4 | Expiry behaviour | Assumed: gym inactive/expired → blocked; member expired → read-only |
| Q5 | Member validity capped by gym validity | Open (assume independent) |
| Q6 | Which program counts | Decided: active program only |
| Q7 | Attendance vs exercises | Assumed: day counts as trained when ≥1 exercise logged or "Asistí hoy" toggled |
| Q8 | Offline | Assumed: out of MVP |
| Q9 | i18n scope | Assumed: gym language for all its users; global catalog translated |
| Q10 | Password reset | Assumed: admin regenerates; forced change on first login |
| Q11 | "About to expire" threshold | Assumed: 15 days |
| Q12 | Photo privacy | Assumed: member + their trainer + gym admin; deleted with member |
| Q13 | Trainer deactivation | Open (assume members become unassigned, programs kept) |
| Q14 | Scale | Open |
| Q15 | Compliance (LGPD / Peru) | Open risk |

## 5. Suggested slicing (feature-branch-chain, ~400 lines per PR)

Tracker branch `feat/gym-saas-mvp`. Final plan lives in `proposal.md`.

1. Backend skeleton (Gradle, Spring Boot, hexagonal layout, Postgres via Docker Compose, Flyway, OpenAPI, health, CI test command).
2. Core schema + tenant context + Testcontainers harness + isolation tests.
3. Auth (now: Clerk JWKS + local user mapping + tenant/expiry enforcement).
4. Superadmin API.
5. Storage module + gym branding API.
6. Gym admin API: people.
7. Programs domain and API.
8. Training log and progress API.
9. Photos and weight API.
10. Web foundation.
11. Superadmin web.
12. Gym admin web A (branding, trainers).
13. Gym admin web B (members, passwords, assignment, validity).
14. Gym admin web C (programs, catalog, video upload).
15. Android foundation (theme, i18n, auth, branding, PostHog, generated client).
16. Android home (dashboard, profile, subscription).
17. Android training (programs, check-off, attendance, video, custom builder).
18. Android progress and trainer mode (photos, weight, trainer, library).
19. Hardening (cross-tenant review, expiry edge cases, E2E, deployment, docs).

Highest risk: slices 2, 3, 7, 8 (may exceed 400 lines; split early).

## Risks

- Cross-tenant data leakage (highest severity).
- Expiry enforcement on already-issued tokens.
- Ambiguity in executed-vs-planned semantics.
- Scope: 3 clients + backend, no web prototypes; solo-developer capacity.
- Media storage cost and bandwidth.
- Personal and body data compliance (LGPD, Peru).
- Prototypes are visual reference only; some behaviours conflict with requirements.
