-- Test-only tenant table: lets the isolation tests exercise `@TenantId` and the RLS pattern before
-- the first real tenant table exists. It follows the exact shape every tenant table must copy.
create table tenant_probe (
    id     uuid primary key,
    gym_id uuid not null references gym (id),
    label  text not null
);

alter table tenant_probe enable row level security;
alter table tenant_probe force row level security;

create policy tenant_probe_isolation on tenant_probe
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());
