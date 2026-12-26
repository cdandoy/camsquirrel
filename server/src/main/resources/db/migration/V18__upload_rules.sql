-- What the rules for the uploads say, see UploadRules. 0: upload it. 1: only if the recognition finds a person, and nobody
-- knows yet. 2: do not upload it.
ALTER TABLE segment ADD COLUMN upload INTEGER NOT NULL DEFAULT 0;
CREATE INDEX segment_waits_for_person ON segment (started_at) WHERE upload = 1;

-- 1: the recognition could not look at a part of the motion.
ALTER TABLE motion_event ADD COLUMN unseen INTEGER NOT NULL DEFAULT 0;
-- Milliseconds between two photos. 0: not known yet.
ALTER TABLE motion_event ADD COLUMN photo_interval INTEGER NOT NULL DEFAULT 0;

CREATE INDEX photo_camera_time ON photo (camera_id, taken_at);

-- The remote copy of a photo. It can stay longer than the photo itself, for example if it is locked.
CREATE TABLE photo_copy (
    photo_id        INTEGER PRIMARY KEY,
    camera_id       TEXT    NOT NULL,
    taken_at        INTEGER NOT NULL,           -- epoch milliseconds
    state           TEXT    NOT NULL CHECK (state IN ('WAITING', 'PENDING', 'STORED')), -- WAITING: not decided yet
    every_ms        INTEGER NOT NULL DEFAULT 0, -- at most one photo of the camera in this time. 0: all
    only_people     INTEGER NOT NULL DEFAULT 0,
    regular         INTEGER NOT NULL DEFAULT 1, -- 0: only uploaded because it is the first one with a person
    remote_key      TEXT,
    size            INTEGER NOT NULL DEFAULT 0, -- of the object
    locked_until    INTEGER NOT NULL DEFAULT 0, -- see segment_copy
    attempts        INTEGER NOT NULL DEFAULT 0,
    next_attempt_at INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX photo_copy_state ON photo_copy (state, next_attempt_at);
CREATE INDEX photo_copy_camera_time ON photo_copy (camera_id, taken_at);
