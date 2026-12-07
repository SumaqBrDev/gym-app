-- Application role: DML only, never owns objects, never bypasses row level security.
-- Migrations run as `gym_owner` (owner of every object); the runtime connects as `gym_app`.
-- The login password is provisioned out of band (ALTER ROLE gym_app PASSWORD ...), never in a migration.
do $$
begin
    if not exists (select 1 from pg_roles where rolname = 'gym_app') then
        create role gym_app login nosuperuser nocreatedb nocreaterole noinherit nobypassrls;
    end if;
end
$$;

-- Nobody gets the schema by default; the app role is granted usage explicitly.
revoke all on schema public from public;
grant usage on schema public to gym_app;

-- Every table created later by the migration owner is automatically usable by the app role.
-- IMPORTANT: `alter default privileges` only covers objects created by the role that runs it, so
-- Flyway MUST run as `gym_owner`; running migrations as any other role leaves new tables without
-- grants for `gym_app`.
alter default privileges in schema public grant select, insert, update, delete on tables to gym_app;
alter default privileges in schema public grant usage, select on sequences to gym_app;

-- A gym is a tenant. `code` is immutable, baked into login usernames and never contains `_`.
create table gym (
    id            uuid primary key default gen_random_uuid(),
    code          text        not null,
    name          text        not null,
    logo_media_id uuid,
    language      text        not null,
    timezone      text        not null,
    status        text        not null default 'ACTIVE',
    valid_until   date        not null,
    version       bigint      not null default 0,
    created_at    timestamptz not null default now(),
    constraint gym_code_unique unique (code),
    constraint gym_code_format check (code ~ '^[a-z0-9]{3,20}$'),
    constraint gym_code_not_reserved check (code <> 'platform'),
    constraint gym_language_valid check (language in ('es', 'en', 'pt-BR')),
    constraint gym_status_valid check (status in ('ACTIVE', 'INACTIVE'))
);

-- Serves the expiring-gyms dashboard.
create index gym_status_valid_until_idx on gym (status, valid_until);
