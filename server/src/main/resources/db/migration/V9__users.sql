CREATE TABLE app_user (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    name        TEXT    NOT NULL COLLATE NOCASE UNIQUE,
    password    TEXT    NOT NULL, -- see Passwords
    admin       INTEGER NOT NULL,
    all_cameras INTEGER NOT NULL,
    created_at  INTEGER NOT NULL  -- epoch milliseconds
);

-- The cameras of a user without all_cameras.
CREATE TABLE user_camera (
    user_id   INTEGER NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    camera_id TEXT    NOT NULL,
    PRIMARY KEY (user_id, camera_id)
);

CREATE TABLE session (
    token_hash TEXT    PRIMARY KEY, -- SHA-256: a copy of the database gives no access
    user_id    INTEGER NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    created_at INTEGER NOT NULL,
    used_at    INTEGER NOT NULL
);
