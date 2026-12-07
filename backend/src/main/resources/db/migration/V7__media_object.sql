-- Media objects kept in private S3-compatible storage (design D12). The row is the authority on who may see an
-- object; the bucket itself is private and only short-lived signed URLs reach it.
-- `gym_id` is NULL for global media (the SUPERADMIN's exercise catalog), which every gym may read.
create table media_object
(
    id            uuid primary key     default gen_random_uuid(),
    gym_id        uuid references gym (id),
    storage_key   text        not null,
    purpose       text        not null,
    content_type  text        not null,
    size_bytes    bigint      not null,
    status        text        not null default 'PENDING',
    owner_user_id uuid,
    created_at    timestamptz not null default now(),
    constraint media_object_storage_key_unique unique (storage_key),
    constraint media_object_status_valid check (status in ('PENDING', 'READY')),
    constraint media_object_size_positive check (size_bytes > 0)
);

-- Serves the cleanup of uploads that never completed.
create index media_object_status_created_at_idx on media_object (status, created_at);
create index media_object_gym_id_idx on media_object (gym_id);

alter table media_object enable row level security;
alter table media_object force row level security;

-- A gym reads and writes its own objects; a privileged role spans tenants and is the only one that writes global ones
-- (`gym_id = app_gym_id()` is never true for a NULL `gym_id`).
create policy media_object_tenant_isolation on media_object
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());

-- Global objects are readable by everybody, and by SELECT only.
create policy media_object_global_read on media_object
    for select
    using (gym_id is null);
