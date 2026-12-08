-- Exercise image gallery (exercise-image-gallery spec, design `catalog` module).
-- An ordered gallery of up to three images per exercise, next to the single `exercise.media_id`. `position` runs 1..3.
-- `ExerciseImageRepository.replace` is the only writer and the domain (`ExerciseGallery`) keeps the positions
-- contiguous from 1; the database enforces only the range and the uniqueness. Each image keeps a foreign key to its
-- media so the cleanup of unused media can never delete an image a gallery still points to. Deleting an exercise
-- deletes its gallery rows and releases the media.
create table exercise_image
(
    exercise_id uuid        not null references exercise (id) on delete cascade,
    position    smallint    not null,
    media_id    uuid        not null references media_object (id),
    created_at  timestamptz not null default now(),
    primary key (exercise_id, position),
    constraint exercise_image_position_valid check (position between 1 and 3),
    constraint exercise_image_media_once unique (exercise_id, media_id)
);

create index exercise_image_media_idx on exercise_image (media_id);

-- The media reference checker looks the single exercise media up by `media_id` too.
create index exercise_media_idx on exercise (media_id) where media_id is not null;

alter table exercise_image enable row level security;
alter table exercise_image force row level security;

-- An image is visible exactly when its exercise is (the subquery is itself subject to the policies of `exercise`) and
-- is written only where the exercise may be written: the own gym's, or any for a privileged role. A foreign key check
-- bypasses row level security, so a written image must also point at media of the same scope as its exercise (a
-- custom exercise: its own gym's media; a global one: global media). `media_id` is qualified because `exercise` has one too.
create policy exercise_image_read on exercise_image
    for select
    using (exists (select 1 from exercise e where e.id = exercise_id));

create policy exercise_image_write on exercise_image
    using (exists (select 1 from exercise e where e.id = exercise_id and (e.gym_id = app_gym_id() or app_is_privileged())))
    with check (exists (
        select 1
        from exercise e
                 join media_object m on m.id = exercise_image.media_id
        where e.id = exercise_image.exercise_id
          and m.gym_id is not distinct from e.gym_id
          and (e.gym_id = app_gym_id() or app_is_privileged())));
