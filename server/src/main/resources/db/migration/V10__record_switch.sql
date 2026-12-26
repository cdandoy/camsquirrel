-- 0: the camera is connected, for the live view, but nothing is recorded.
ALTER TABLE camera ADD COLUMN record INTEGER NOT NULL DEFAULT 1;
