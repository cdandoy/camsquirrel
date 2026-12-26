-- What the photo shows: 'PERSON', 'PET', 'CAR', separated by commas. Empty: none of them. NULL: not analyzed yet.
ALTER TABLE photo ADD COLUMN objects TEXT;
CREATE INDEX photo_not_analyzed ON photo (taken_at) WHERE objects IS NULL;
