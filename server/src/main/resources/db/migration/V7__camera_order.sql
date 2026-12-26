-- The order of the cameras in all lists, chosen by the user. Until then: by name.
ALTER TABLE camera ADD COLUMN position INTEGER NOT NULL DEFAULT 0;
UPDATE camera SET position = (SELECT count(*) FROM camera c
                              WHERE c.name COLLATE NOCASE < camera.name COLLATE NOCASE
                                 OR (c.name = camera.name COLLATE NOCASE AND c.id < camera.id));
