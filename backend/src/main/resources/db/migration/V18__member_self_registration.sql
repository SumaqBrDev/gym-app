-- Member self-registration: an account has an origin and a self-registered one must be approved before it is ACTIVE.
-- AWAITING_APPROVAL is distinct from PENDING (provisioning in flight): the reconciler settles PENDING, never AWAITING_APPROVAL.
alter table app_user drop constraint app_user_status_valid;
alter table app_user add constraint app_user_status_valid
    check (status in ('PENDING', 'ACTIVE', 'DISABLED', 'FAILED', 'AWAITING_APPROVAL', 'REJECTED'));

alter table app_user add column origin text not null default 'ADMIN';
alter table app_user add constraint app_user_origin_valid check (origin in ('ADMIN', 'SELF'));
alter table app_user add column approved_at timestamptz;

-- A SELF account can only be ACTIVE once approved, whatever code path writes the row.
alter table app_user add constraint app_user_self_approved
    check (origin <> 'SELF' or status <> 'ACTIVE' or approved_at is not null);

-- The admin's approval queue and the per-gym cap read the open self-registrations of one gym.
-- Only a self-registered account is ever approved.
alter table app_user add constraint app_user_approved_is_self check (origin = 'SELF' or approved_at is null);

create index app_user_awaiting_approval_idx on app_user (gym_id) where status = 'AWAITING_APPROVAL';
