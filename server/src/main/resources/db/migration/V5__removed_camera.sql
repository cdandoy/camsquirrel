-- A removed camera whose recordings are not all deleted yet. Its id is not free until then.
CREATE TABLE removed_camera (
    id         TEXT PRIMARY KEY,
    removed_at INTEGER NOT NULL -- epoch milliseconds
);
