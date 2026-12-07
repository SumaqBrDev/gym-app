-- Replay protection for account provisioning (design D8): one row per `Idempotency-Key` a gym used.
-- It is tenant data (it names a gym's user), so it carries the same RLS pattern as every tenant table.
-- `fingerprint` is a SHA-256 of the request, so a reused key with a different request is detectable
-- without storing the request itself. Removing the user removes its keys.
create table idempotency_key (
    gym_id      uuid        not null,
    key         text        not null,
    fingerprint text        not null,
    user_id     uuid        not null,
    created_at  timestamptz not null default now(),
    primary key (gym_id, key),
    constraint idempotency_key_length check (char_length(key) between 1 and 255),
    -- Deferred: the key is claimed before the user row it points to is inserted in the same transaction.
    constraint idempotency_key_user_fk foreign key (gym_id, user_id)
        references app_user (gym_id, id) on delete cascade deferrable initially deferred
);

create index idempotency_key_user_idx on idempotency_key (gym_id, user_id);

alter table idempotency_key enable row level security;
alter table idempotency_key force row level security;

create policy idempotency_key_tenant_isolation on idempotency_key
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());
