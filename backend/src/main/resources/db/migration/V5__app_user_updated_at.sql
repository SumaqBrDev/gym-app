-- Last time the row changed. Provisioning uses it to tell a PENDING user that is still being created
-- from one stranded by a crash: the former is touched seconds ago, the latter is not touched again.
-- Application code sets it on every status change (there is no trigger on purpose: it is part of the
-- same statement that changes the status, so the two cannot drift).
alter table app_user add column updated_at timestamptz not null default now();
