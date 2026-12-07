-- Integrity of a completed upload (design D12).
-- `etag` is the ETag the storage reported for the object when it was verified (null until the upload completes).
-- `upload_expires_at` is when the signed PUT URL stops working (5 minutes after it was issued): until then the file
-- could still be replaced through that URL, so a read inside the window re-checks the ETag. Rows from before this
-- migration have neither and are treated as out of their window.
alter table media_object
    add column etag              text,
    add column upload_expires_at timestamptz;

-- Serves the per-user cap of live pending uploads.
create index media_object_owner_pending_idx on media_object (owner_user_id, upload_expires_at) where status = 'PENDING';
