-- Keep this migration transactional; do not set executeInTransaction=false.
-- Owners of a media are tied to it by foreign keys (`exercise.media_id` already is, in V9), so the cleanup of unused media
-- cannot delete a media that was claimed after it checked: the delete fails instead and the media stays.
-- `media_object.owner_user_id` has no foreign key on purpose: deleting a member never fails on the uploads they made; the
-- media they leave unreferenced is reaped after its grace period.
alter table gym
    add constraint gym_logo_media_fk foreign key (logo_media_id) references media_object (id);
alter table member_profile
    add constraint member_profile_avatar_media_fk foreign key (avatar_media_id) references media_object (id);
