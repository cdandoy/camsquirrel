package camsquirrel.motion;

import camsquirrel.Database;
import camsquirrel.recognition.Thing;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;

@Singleton
public class MotionEvents {
    /** {@code things} is null until the photo is analyzed. */
    @Serdeable
    public record Photo(long id, long takenAt, @Nullable List<Thing> things) {
    }

    /** {@code video}: a part of it can be played. */
    @Serdeable
    public record Event(long id, String cameraId, long startedAt, long endedAt, boolean video, List<Photo> photos) {
    }

    private static final Database.Row<Event> ROW =
            rs -> new Event(rs.getLong("id"), rs.getString("camera_id"), rs.getLong("started_at"), rs.getLong("ended_at"), rs.getBoolean("video"),
                    photos(rs.getString("photos")));

    private final Database database;

    public MotionEvents(Database database) {
        this.database = database;
    }

    /** "1:1798120000000:PERSON,PET;2:1798120010000:;3:1798120020000:?": "?" is not analyzed yet. */
    private static List<Photo> photos(@Nullable String list) {
        if (list == null) return List.of();
        return Arrays.stream(list.split(";")).map(p -> p.split(":", 3))
                .map(p -> new Photo(Long.parseLong(p[0]), Long.parseLong(p[1]), things(p[2]))).toList();
    }

    private static @Nullable List<Thing> things(String list) {
        if (list.equals("?")) return null;
        return list.isEmpty() ? List.of() : Arrays.stream(list.split(",")).map(Thing::valueOf).toList();
    }

    long start(String cameraId, long at) {
        return database.transaction(s -> {
            s.update("INSERT INTO motion_event (camera_id, started_at, ended_at, next_photo_at, next_sample_at) VALUES (?, ?, ?, ?, ?)", cameraId, at, at, at, at);
            return s.query(rs -> rs.getLong(1), "SELECT last_insert_rowid()").getFirst();
        });
    }

    /** An event of another installation. It gets no photos: its recording is not on the local disk. */
    public void restore(String cameraId, long from, long to) {
        database.update("""
                INSERT INTO motion_event (camera_id, started_at, ended_at, next_photo_at, next_sample_at)
                SELECT ?1, ?2, ?3, ?3 + 1, ?3 + 1
                WHERE NOT EXISTS (SELECT 1 FROM motion_event WHERE camera_id = ?1 AND started_at < ?3 AND ended_at > ?2)
                """, cameraId, from, to);
    }

    void extend(long id, long until) {
        database.update("UPDATE motion_event SET ended_at = ? WHERE id = ?", until, id);
    }

    /** The events that overlap the period, newest first. Without a camera id: of all cameras. */
    public List<Event> between(@Nullable String cameraId, long from, long to, int limit) {
        return database.query(ROW, """
                SELECT e.*, (SELECT group_concat(id || ':' || taken_at || ':' || ifnull(objects, '?'), ';') FROM (SELECT * FROM photo
                             WHERE event_id = e.id ORDER BY taken_at)) AS photos,
                       EXISTS (SELECT 1 FROM segment s WHERE s.camera_id = e.camera_id AND s.started_at > e.started_at - 600000 AND s.started_at <= e.ended_at
                               AND s.started_at + s.duration_ms > e.started_at
                               AND EXISTS (SELECT 1 FROM segment_copy c WHERE c.segment_id = s.id AND c.state = 'STORED')) AS video
                FROM motion_event e WHERE (?1 IS NULL OR camera_id = ?1) AND started_at < ?3 AND ended_at > ?2
                ORDER BY started_at DESC LIMIT ?4
                """, cameraId, from, to, limit);
    }

    public void deleteCamera(String cameraId) {
        database.update("DELETE FROM motion_event WHERE camera_id = ?", cameraId);
    }

    /** Forgets the events that have no recording any more. */
    public void deleteBefore(long cutoff) {
        database.update("DELETE FROM motion_event WHERE ended_at < ?", cutoff);
    }
}
