-- Defense in depth for tenant-management: the code, status, validity and timezone of a gym belong to the platform.
-- Row level security lets a gym admin update their own gym row, so this trigger refuses a change of those columns
-- unless the transaction runs as a privileged role (SUPERADMIN or SYSTEM). The name and language stay editable.
create function gym_guard_protected_columns() returns trigger
    language plpgsql
as $$
begin
    if (new.code is distinct from old.code
        or new.status is distinct from old.status
        or new.valid_until is distinct from old.valid_until
        or new.timezone is distinct from old.timezone)
        and not app_is_privileged() then
        raise exception 'gym column change requires privilege' using errcode = '42501';
    end if;
    return new;
end
$$;

create trigger gym_protected_columns
    before update on gym
    for each row execute function gym_guard_protected_columns();
