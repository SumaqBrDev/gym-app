-- Workout tracking (workout-tracking spec, design `training` module).
-- A session is what a member did for one scheduled day: `scheduled_date` is the date of the plan it fulfills and
-- `performed_on` is the date the first log was made, set by the server from the gym's calendar (design D16). A make-up
-- of yesterday's day is performed one day after it was scheduled. Nothing a member did is ever lost to an edit: a log
-- points at a `program_exercise`, and the programs retire those rows instead of deleting them.
-- Everything cascades from the member, so deleting a member deletes their history without any listener.

-- Target of the composite foreign key that keeps a log and the program exercise it names inside one gym.
alter table program_exercise add constraint program_exercise_gym_id_unique unique (gym_id, id);

create table workout_session
(
    id             uuid primary key     default gen_random_uuid(),
    gym_id         uuid        not null,
    member_id      uuid        not null,
    program_id     uuid        not null,
    program_day_id uuid        not null,
    scheduled_date date        not null,
    performed_on   date        not null,
    -- The member's own "attended" toggle; a day with at least one log counts as attended whatever this says.
    attended       boolean     not null default false,
    created_at     timestamptz not null default now(),
    constraint workout_session_gym_id_unique unique (gym_id, id),
    constraint workout_session_member_day_date_unique unique (member_id, program_day_id, scheduled_date),
    constraint workout_session_member_fk foreign key (gym_id, member_id) references app_user (gym_id, id) on delete cascade,
    constraint workout_session_program_fk foreign key (gym_id, program_id) references program (gym_id, id) on delete cascade,
    constraint workout_session_day_fk foreign key (gym_id, program_day_id) references program_day (gym_id, id) on delete cascade,
    -- Today's day, or the make-up of yesterday's (workout-tracking: Log date rules).
    constraint workout_session_performed_valid check (performed_on - scheduled_date in (0, 1))
);

create index workout_session_member_date_idx on workout_session (gym_id, member_id, scheduled_date);

create table exercise_log
(
    id                  uuid primary key     default gen_random_uuid(),
    gym_id              uuid        not null,
    session_id          uuid        not null,
    program_exercise_id uuid        not null,
    completed_at        timestamptz not null default now(),
    constraint exercise_log_session_exercise_unique unique (session_id, program_exercise_id),
    constraint exercise_log_session_fk foreign key (gym_id, session_id) references workout_session (gym_id, id) on delete cascade,
    constraint exercise_log_exercise_fk foreign key (gym_id, program_exercise_id) references program_exercise (gym_id, id) on delete cascade
);

create index exercise_log_exercise_idx on exercise_log (program_exercise_id);

alter table workout_session enable row level security;
alter table workout_session force row level security;
alter table exercise_log enable row level security;
alter table exercise_log force row level security;

create policy workout_session_tenant_isolation on workout_session
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());

create policy exercise_log_tenant_isolation on exercise_log
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());
