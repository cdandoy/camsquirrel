-- segment.undecided has a third value. 2: no motion. The segment stays on the local disk for a short time (setting
-- full-retention), and is never uploaded.
CREATE INDEX segment_quiet ON segment (started_at) WHERE undecided = 2;
