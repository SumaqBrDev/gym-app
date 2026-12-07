-- Progress photos (body-tracking spec, design `body` module).
-- A photo is a media object that a member attached to their own history: `taken_at` is the server's time when it was
-- attached, never the client's, and `weight_kg` is the optional snapshot of the weight at that moment.
-- Deleting the member deletes their photo rows; the media they point to is left unreferenced and the cleanup of unused
-- media reaps it (the object in the bucket goes with it).

create table progress_photo
(
    id         uuid primary key     default gen_random_uuid(),
    gym_id     uuid         not null,
    member_id  uuid         not null,
    media_id   uuid         not null,
    taken_at   timestamptz  not null default now(),
    weight_kg  numeric(5, 2),
    constraint progress_photo_media_unique unique (media_id),
    constraint progress_photo_weight_valid check (weight_kg is null or weight_kg between 20 and 400),
    constraint progress_photo_member_fk foreign key (gym_id, member_id) references app_user (gym_id, id) on delete cascade,
    constraint progress_photo_media_fk foreign key (media_id) references media_object (id)
);

create index progress_photo_member_taken_idx on progress_photo (gym_id, member_id, taken_at desc);

alter table progress_photo enable row level security;
alter table progress_photo force row level security;

create policy progress_photo_tenant_isolation on progress_photo
    using (gym_id = app_gym_id() or app_is_privileged())
    with check (gym_id = app_gym_id() or app_is_privileged());
