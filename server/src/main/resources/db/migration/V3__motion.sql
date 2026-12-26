-- The low-quality stream for the motion detection. NULL: use the recorded stream.
ALTER TABLE camera ADD COLUMN motion_path TEXT;
ALTER TABLE camera ADD COLUMN motion_sensitivity TEXT NOT NULL DEFAULT 'MEDIUM' CHECK (motion_sensitivity IN ('OFF', 'LOW', 'MEDIUM', 'HIGH'));
ALTER TABLE camera ADD COLUMN record_mode TEXT NOT NULL DEFAULT 'ALL' CHECK (record_mode IN ('ALL', 'MOTION'));
UPDATE camera SET motion_path = '/stream2' WHERE path = '/stream1';

-- 1: a camera that keeps only motion recorded it, and nobody has decided yet to keep or to delete it.
ALTER TABLE segment ADD COLUMN undecided INTEGER NOT NULL DEFAULT 0;
CREATE INDEX segment_undecided ON segment (started_at) WHERE undecided = 1;

CREATE TABLE motion_event (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    camera_id  TEXT    NOT NULL,
    started_at INTEGER NOT NULL, -- epoch milliseconds
    ended_at   INTEGER NOT NULL  -- the last motion so far
);
CREATE INDEX motion_event_camera_time ON motion_event (camera_id, started_at);
CREATE INDEX motion_event_time ON motion_event (started_at);
