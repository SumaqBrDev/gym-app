-- Exercise catalog (exercise-catalog spec, design `catalog` module).
-- `gym_id` is NULL for the global catalog (managed by the SUPERADMIN, readable by every gym) and the owning gym for a
-- custom exercise. An exercise is never deleted once programs use it: it is retired through `archived_at`.
create table exercise
(
    id           uuid primary key     default gen_random_uuid(),
    gym_id       uuid references gym (id),
    muscle_group text        not null,
    equipment    text        not null,
    media_id     uuid references media_object (id),
    media_type   text,
    archived_at  timestamptz,
    version      bigint      not null default 0,
    created_at   timestamptz not null default now(),
    constraint exercise_muscle_group_valid check (muscle_group in
        ('chest', 'back', 'shoulders', 'biceps', 'triceps', 'forearms', 'abs', 'glutes', 'quadriceps', 'hamstrings',
         'calves', 'full_body', 'cardio')),
    constraint exercise_equipment_valid check (equipment in
        ('barbell', 'dumbbell', 'machine', 'cable', 'bodyweight', 'kettlebell', 'band', 'other')),
    constraint exercise_media_type_valid check (media_type in ('VIDEO', 'IMAGE', 'ANIMATION')),
    constraint exercise_media_pair check ((media_id is null) = (media_type is null))
);

create index exercise_gym_muscle_group_idx on exercise (gym_id, muscle_group);

-- Global exercises carry one row per language (es, en, pt-BR); a custom exercise has a single row.
create table exercise_translation
(
    exercise_id uuid not null references exercise (id) on delete cascade,
    locale      text not null,
    name        text not null,
    description text,
    primary key (exercise_id, locale),
    constraint exercise_translation_locale_valid check (locale in ('es', 'en', 'pt-BR'))
);

alter table exercise enable row level security;
alter table exercise force row level security;

-- A gym reads and writes its own exercises; a privileged role spans tenants and is the only one that writes global
-- ones (`gym_id = app_gym_id()` is never true for a NULL `gym_id`).
create policy exercise_tenant_isolation on exercise
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());

-- Global exercises are readable by everybody, and by SELECT only.
create policy exercise_global_read on exercise
    for select
    using (gym_id is null);

alter table exercise_translation enable row level security;
alter table exercise_translation force row level security;

-- A translation is visible exactly when its exercise is (the subquery is itself subject to the policies of `exercise`)
-- and is written only where the exercise may be written.
create policy exercise_translation_read on exercise_translation
    for select
    using (exists (select 1 from exercise e where e.id = exercise_id));

create policy exercise_translation_write on exercise_translation
    using (exists (select 1 from exercise e where e.id = exercise_id and (e.gym_id = app_gym_id() or app_is_privileged())))
    with check (exists (select 1 from exercise e where e.id = exercise_id and (e.gym_id = app_gym_id() or app_is_privileged())));
