-- The recognition also looks at pictures between the photos, from this time on. After ended_at: there is nothing to do,
-- unless the motion goes on.
ALTER TABLE motion_event ADD COLUMN next_sample_at INTEGER NOT NULL DEFAULT 0;
UPDATE motion_event SET next_sample_at = started_at;
