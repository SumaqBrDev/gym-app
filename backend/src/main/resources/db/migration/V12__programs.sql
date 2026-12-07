-- Training programs (training-programs spec, design `programs` module).
-- Every table belongs to one gym and is reachable only by it. A program belongs to a member of that gym through a composite
-- foreign key that cascades, so deleting a member deletes their programs without any listener.
-- Nothing a log can point at is ever deleted by an edit: a day or an exercise taken out of a program is retired through
-- `removed_at`, and a deleted program is archived through `archived_at`, so the history that references them stays valid.
create table program
(
    id            uuid primary key     default gen_random_uuid(),
    gym_id        uuid        not null,
    member_id     uuid        not null,
    -- Who wrote it; unset if that account is ever removed (the program stays with the member).
    created_by    uuid,
    source        text        not null,
    name          text        not null,
    days_per_week smallint    not null,
    archived_at   timestamptz,
    version       bigint      not null default 0,
    created_at    timestamptz not null default now(),
    -- Target of the composite foreign keys that keep days and the member's active program inside one gym.
    constraint program_gym_id_unique unique (gym_id, id),
    constraint program_member_fk foreign key (gym_id, member_id) references app_user (gym_id, id) on delete cascade,
    constraint program_creator_fk foreign key (gym_id, created_by) references app_user (gym_id, id) on delete set null (created_by),
    constraint program_source_valid check (source in ('TRAINER', 'SELF')),
    constraint program_days_per_week_valid check (days_per_week between 1 and 7)
);

create index program_member_idx on program (gym_id, member_id) where archived_at is null;

create table program_day
(
    id         uuid primary key     default gen_random_uuid(),
    gym_id     uuid     not null,
    program_id uuid     not null,
    position   smallint not null,
    -- ISO weekday, Monday = 1 (training-programs: Weekly schedule mapping).
    weekday    smallint not null,
    label      text     not null,
    removed_at timestamptz,
    constraint program_day_gym_id_unique unique (gym_id, id),
    constraint program_day_program_fk foreign key (gym_id, program_id) references program (gym_id, id) on delete cascade,
    constraint program_day_position_valid check (position between 1 and 7),
    constraint program_day_weekday_valid check (weekday between 1 and 7)
);

-- Weekdays are distinct among the days a program has; a retired day no longer holds its weekday.
create unique index program_day_weekday_unique on program_day (program_id, weekday) where removed_at is null;

create table program_exercise
(
    id             uuid primary key     default gen_random_uuid(),
    gym_id         uuid     not null,
    program_day_id uuid     not null,
    -- No cascade: an exercise that programs reference is retired by the catalog, never deleted.
    exercise_id    uuid     not null references exercise (id),
    sets           smallint not null,
    reps           smallint not null,
    -- Order inside the day; edits renumber it, so it is not unique.
    position       smallint not null,
    removed_at     timestamptz,
    constraint program_exercise_day_fk foreign key (gym_id, program_day_id) references program_day (gym_id, id) on delete cascade,
    constraint program_exercise_sets_valid check (sets >= 1),
    constraint program_exercise_reps_valid check (reps >= 1),
    constraint program_exercise_position_valid check (position >= 1)
);

create index program_exercise_day_idx on program_exercise (program_day_id);
create index program_exercise_exercise_idx on program_exercise (exercise_id);

alter table program enable row level security;
alter table program force row level security;
alter table program_day enable row level security;
alter table program_day force row level security;
alter table program_exercise enable row level security;
alter table program_exercise force row level security;

create policy program_tenant_isolation on program
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());

create policy program_day_tenant_isolation on program_day
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());

create policy program_exercise_tenant_isolation on program_exercise
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());

-- The member's active program (training-programs: Active program). Deleting the program leaves the member with none; only
-- the program column is cleared, `gym_id` is part of the member's own key.
alter table member_profile
    add constraint member_profile_active_program_fk foreign key (gym_id, active_program_id)
        references program (gym_id, id) on delete set null (active_program_id);
