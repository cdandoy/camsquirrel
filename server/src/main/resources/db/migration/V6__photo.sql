-- The time of the next photo. After ended_at: there is nothing to do, unless the motion goes on.
ALTER TABLE motion_event ADD COLUMN next_photo_at INTEGER NOT NULL DEFAULT 0;
UPDATE motion_event SET next_photo_at = started_at;

-- The file is photos/<camera_id>/<taken_at>.jpg in the data folder. A photo without its event is deleted.
CREATE TABLE photo (
    id        INTEGER PRIMARY KEY AUTOINCREMENT,
    event_id  INTEGER NOT NULL,
    camera_id TEXT    NOT NULL,
    taken_at  INTEGER NOT NULL -- epoch milliseconds
);
CREATE INDEX photo_event ON photo (event_id, taken_at);
