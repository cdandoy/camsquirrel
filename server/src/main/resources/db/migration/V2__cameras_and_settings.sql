CREATE TABLE camera (
    id       TEXT    PRIMARY KEY,       -- also the MediaMTX path and the folder name
    name     TEXT    NOT NULL,
    host     TEXT    NOT NULL,
    port     INTEGER NOT NULL,
    path     TEXT    NOT NULL,
    username TEXT,
    password TEXT,                      -- encrypted, see SecretBox
    enabled  INTEGER NOT NULL DEFAULT 1
);

-- The cameras of the configuration file that were already copied: a removed camera must not come back.
CREATE TABLE camera_import (
    id TEXT PRIMARY KEY
);

CREATE TABLE setting (
    name  TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
