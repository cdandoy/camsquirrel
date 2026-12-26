package camsquirrel.recording;

import camsquirrel.Database;
import jakarta.inject.Singleton;

import java.time.Duration;

/** How long each store keeps the recordings. The configuration file gives the values until someone changes them. */
@Singleton
public class RetentionSettings {
    /** {@code full}: see {@link RecordingConfig}. */
    public record Retention(Duration full, Duration local, Duration remote) {
    }

    private final Database database;
    private final RecordingConfig defaults;

    RetentionSettings(Database database, RecordingConfig defaults) {
        this.database = database;
        this.defaults = defaults;
    }

    public Retention get() {
        return new Retention(read("full-retention", defaults.fullRetention()), read("local-retention", defaults.localRetention()), read("remote-retention", defaults.remoteRetention()));
    }

    public void set(Retention retention) {
        String sql = "INSERT INTO setting (name, value) VALUES (?, ?) ON CONFLICT (name) DO UPDATE SET value = excluded.value";
        database.transaction(s -> s.update(sql, "full-retention", retention.full().toString())
                + s.update(sql, "local-retention", retention.local().toString())
                + s.update(sql, "remote-retention", retention.remote().toString()));
    }

    private Duration read(String name, Duration defaultValue) {
        return database.query(rs -> Duration.parse(rs.getString(1)), "SELECT value FROM setting WHERE name = ?", name)
                .stream().findFirst().orElse(defaultValue);
    }
}
