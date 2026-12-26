-- Uploads that were turned off and on again: the recordings of before were not in the queue any more.
INSERT INTO segment_copy (segment_id, store, state)
SELECT s.id, 'REMOTE', 'PENDING' FROM segment s JOIN segment_copy l ON l.segment_id = s.id AND l.store = 'LOCAL'
WHERE s.undecided = 0
  AND NOT EXISTS (SELECT 1 FROM segment_copy r WHERE r.segment_id = s.id AND r.store = 'REMOTE')
  AND EXISTS (SELECT 1 FROM setting WHERE name = 'remote-storage' AND json_extract(value, '$.enabled') = 1);
