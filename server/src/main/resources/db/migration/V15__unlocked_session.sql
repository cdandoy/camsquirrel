-- Until this time (epoch milliseconds), an administrator can change something without the password.
ALTER TABLE session ADD COLUMN unlocked_until INTEGER NOT NULL DEFAULT 0;
