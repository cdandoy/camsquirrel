-- Wrong passwords since the last correct one. Also for names without a user: the answer must not tell which names exist.
CREATE TABLE login_failure (
    name    TEXT    PRIMARY KEY COLLATE NOCASE,
    count   INTEGER NOT NULL,
    next_at INTEGER NOT NULL, -- epoch milliseconds: no attempt before this time
    last_at INTEGER NOT NULL
);
