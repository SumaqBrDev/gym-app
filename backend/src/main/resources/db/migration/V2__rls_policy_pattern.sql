-- Row level security pattern shared by every tenant table (design D2/D3).
-- The application sets `app.gym_id` and `app.role` transaction-locally; with neither set, every
-- policy evaluates to false, so queries return zero rows and writes are rejected (fail closed).

-- The tenant bound to the current transaction, or NULL when unset or empty.
create function app_gym_id() returns uuid
    language sql stable
as $$ select nullif(current_setting('app.gym_id', true), '')::uuid $$;

-- True for platform-level roles that are allowed to span tenants.
create function app_is_privileged() returns boolean
    language sql stable
as $$ select coalesce(current_setting('app.role', true) in ('SUPERADMIN', 'SYSTEM'), false) $$;

-- `gym_app` is not the table owner and has no BYPASSRLS, so the policy always applies to it.
-- Every tenant table MUST both ENABLE and FORCE row level security: ENABLE alone exempts the table
-- owner (`gym_owner`), and FORCE makes the owner subject to the policy as well, so a migration or
-- ops session without a tenant context cannot read or write tenant rows by accident.
-- Tenant tables created later copy this shape with `gym_id = app_gym_id()`; `gym` itself is the
-- tenant, so it compares `id`.
alter table gym enable row level security;
alter table gym force row level security;

create policy gym_tenant_isolation on gym
    using (id = app_gym_id() or app_is_privileged())
    with check (id = app_gym_id() or app_is_privileged());
