CREATE TABLE segment (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    camera_id   TEXT    NOT NULL,
    rel_path    TEXT    NOT NULL UNIQUE, -- also the object key in the remote store
    started_at  INTEGER NOT NULL,        -- epoch milliseconds
    duration_ms INTEGER NOT NULL,
    init_size   INTEGER NOT NULL,        -- bytes before the first fragment
    size        INTEGER NOT NULL,
    pcm_track   INTEGER NOT NULL         -- track id of raw PCM sound, or 0
);
CREATE INDEX segment_camera_time ON segment (camera_id, started_at);

-- One row for each place that has, or must receive, the segment.
CREATE TABLE segment_copy (
    segment_id      INTEGER NOT NULL REFERENCES segment (id) ON DELETE CASCADE,
    store           TEXT    NOT NULL CHECK (store IN ('LOCAL', 'REMOTE')),
    state           TEXT    NOT NULL CHECK (state IN ('PENDING', 'STORED')),
    attempts        INTEGER NOT NULL DEFAULT 0,
    next_attempt_at INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (segment_id, store)
);
CREATE INDEX segment_copy_pending ON segment_copy (state, next_attempt_at);
