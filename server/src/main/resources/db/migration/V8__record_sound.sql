-- 0: the sound is removed from each file when it is complete.
ALTER TABLE camera ADD COLUMN record_sound INTEGER NOT NULL DEFAULT 1;
-- segment.pcm_track has a third value. -1: the file has no sound track.
