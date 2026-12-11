-- A gym opts in to member self-registration; off by default so no existing gym exposes the public endpoint.
-- Not a protected column (see V6): the gym admin toggles it through the own-gym update.
alter table gym add column member_self_registration boolean not null default false;
