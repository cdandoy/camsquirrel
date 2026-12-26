package camsquirrel.recording;

import camsquirrel.Database;
import jakarta.inject.Singleton;

import java.util.HashMap;
import java.util.Map;

/** What goes to the remote store. A change applies to new recordings and photos only. */
@Singleton
public class UploadRules {
    /**
     * @param video        false: only photos
     * @param photos       with the video, also upload all photos
     * @param photoSeconds without the video: at most one photo of each camera in this time
     * @param onlyPeople   only the motions in which the recognition finds a person
     */
    public record Rules(boolean video, boolean photos, int photoSeconds, boolean onlyPeople) {
        public boolean uploadsPhotos() {
            return photos || !video;
        }

        /** 0: all photos. */
        public long photoIntervalMs() {
            return video ? 0 : photoSeconds * 1000L;
        }
    }

    private final Database database;

    public UploadRules(Database database) {
        this.database = database;
    }

    public Rules get() {
        Map<String, String> values = new HashMap<>();
        database.query(rs -> values.put(rs.getString(1), rs.getString(2)), "SELECT name, value FROM setting WHERE name LIKE 'upload-%'");
        return new Rules(Boolean.parseBoolean(values.getOrDefault("upload-video", "true")), Boolean.parseBoolean(values.get("upload-photos")),
                Integer.parseInt(values.getOrDefault("upload-photo-seconds", "5")), Boolean.parseBoolean(values.get("upload-only-people")));
    }

    public void set(Rules rules) {
        String sql = "INSERT INTO setting (name, value) VALUES (?, ?) ON CONFLICT (name) DO UPDATE SET value = excluded.value";
        database.transaction(s -> s.update(sql, "upload-video", String.valueOf(rules.video()))
                + s.update(sql, "upload-photos", String.valueOf(rules.photos()))
                + s.update(sql, "upload-photo-seconds", String.valueOf(rules.photoSeconds()))
                + s.update(sql, "upload-only-people", String.valueOf(rules.onlyPeople())));
    }
}
