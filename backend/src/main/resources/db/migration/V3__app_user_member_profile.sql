-- Local users are the source of truth for role and gym (design D5/D6); Clerk only authenticates.
-- `gym_id` is NULL only for the SUPERADMIN, who belongs to no tenant.
create table app_user (
    id                   uuid primary key default gen_random_uuid(),
    gym_id               uuid references gym (id),
    clerk_user_id        text,
    username             text        not null,
    display_name         text        not null,
    role                 text        not null,
    status               text        not null default 'PENDING',
    must_change_password boolean     not null default false,
    version              bigint      not null default 0,
    created_at           timestamptz not null default now(),
    constraint app_user_clerk_user_unique unique (clerk_user_id),
    constraint app_user_gym_username_unique unique (gym_id, username),
    -- Target of the composite foreign keys that keep related rows inside one gym.
    constraint app_user_gym_id_unique unique (gym_id, id),
    constraint app_user_username_format check (username ~ '^[a-z0-9.]{3,30}$'),
    constraint app_user_role_valid check (role in ('MEMBER', 'TRAINER', 'GYM_ADMIN', 'SUPERADMIN')),
    constraint app_user_status_valid check (status in ('PENDING', 'ACTIVE', 'DISABLED', 'FAILED')),
    constraint app_user_role_gym check ((role = 'SUPERADMIN') = (gym_id is null))
);

-- NULLs are distinct in the unique constraint above, so superadmin usernames need their own guard.
create unique index app_user_superadmin_username_unique on app_user (username) where gym_id is null;

alter table app_user enable row level security;
alter table app_user force row level security;

create policy app_user_tenant_isolation on app_user
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());

-- Member-only data. `active_program_id` and `avatar_media_id` get their foreign keys when the
-- program and media tables arrive.
-- `trainer_id` is only guaranteed to be a user of the same gym by the composite key; that the
-- user has role TRAINER is checked by the use case that assigns the trainer, not by a trigger.
create table member_profile (
    user_id                uuid primary key,
    gym_id                 uuid          not null,
    trainer_id             uuid,
    membership_valid_until date          not null,
    height_cm              numeric(5, 2),
    start_weight_kg        numeric(5, 2),
    current_weight_kg      numeric(5, 2),
    target_weight_kg       numeric(5, 2),
    avatar_media_id        uuid,
    active_program_id      uuid,
    active_program_since   date,
    constraint member_profile_user_fk foreign key (gym_id, user_id) references app_user (gym_id, id),
    constraint member_profile_trainer_fk foreign key (gym_id, trainer_id) references app_user (gym_id, id)
);

create index member_profile_gym_trainer_idx on member_profile (gym_id, trainer_id);

alter table member_profile enable row level security;
alter table member_profile force row level security;

create policy member_profile_tenant_isolation on member_profile
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());
