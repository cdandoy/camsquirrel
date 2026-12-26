-- The object of a remote copy. NULL: an older copy, not encrypted, with the rel_path of the segment as its key.
ALTER TABLE segment_copy ADD COLUMN remote_key TEXT;
-- With S3 Object Lock, nobody can delete the object before this time (epoch milliseconds). 0: not locked.
ALTER TABLE segment_copy ADD COLUMN locked_until INTEGER NOT NULL DEFAULT 0;
