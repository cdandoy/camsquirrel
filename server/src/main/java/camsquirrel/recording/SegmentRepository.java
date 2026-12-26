package camsquirrel.recording;

import camsquirrel.Database;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

@Singleton
public class SegmentRepository {
    private static final long QUARTER_MS = 900_000;
    /** Two segments that follow each other can have a small hole between them. As in RecordedVideo.tsx. */
    private static final long HOLE_MS = 1500;
    /** The + keeps SQLite away from the index of the state, which it would read from its start for each segment. */
    private static final String PLAYABLE = "EXISTS (SELECT 1 FROM segment_copy c WHERE c.segment_id = s.id AND +c.state = 'STORED')";
    private static final String SELECT = """
            SELECT s.*,
                   EXISTS (SELECT 1 FROM segment_copy c WHERE c.segment_id = s.id AND c.store = 'LOCAL' AND c.state = 'STORED') AS is_local,
                   EXISTS (SELECT 1 FROM segment_copy c WHERE c.segment_id = s.id AND c.store = 'REMOTE' AND c.state = 'STORED') AS is_remote,
                   (SELECT remote_key FROM segment_copy c WHERE c.segment_id = s.id AND c.store = 'REMOTE') AS remote_key,
                   (SELECT locked_until FROM segment_copy c WHERE c.segment_id = s.id AND c.store = 'REMOTE') AS locked_until
            FROM segment s
            """;

    /** What the rules for the uploads say about a new segment. The order is that of the numbers in the database. */
    public enum Upload { YES, IF_PERSON, NO }

    private final Database database;

    SegmentRepository(Database database) {
        this.database = database;
    }

    /**
     * Registers a finished local file, and queues its upload in the same transaction. False if it is already known.
     *
     * @param undecided nobody knows yet if there is motion, see {@link #undecided}. {@code upload} must then be false.
     * @param rule      if it may be uploaded at all
     */
    public boolean insert(String cameraId, String relPath, long startedAt, Fmp4Info info, boolean upload, boolean undecided, Upload rule) {
        return database.transaction(s -> {
            int inserted = s.update("""
                    INSERT INTO segment (camera_id, rel_path, started_at, duration_ms, init_size, size, pcm_track, undecided, upload)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (rel_path) DO NOTHING
                    """, cameraId, relPath, startedAt, info.durationMs(), info.initSize(), info.size(), info.pcmTrack(), undecided ? 1 : 0, rule.ordinal());
            if (inserted == 0) return false;
            String copy = "INSERT INTO segment_copy (segment_id, store, state) SELECT id, ?, ? FROM segment WHERE rel_path = ?";
            s.update(copy, "LOCAL", "STORED", relPath);
            if (upload && rule == Upload.YES) s.update(copy, "REMOTE", "PENDING", relPath);
            return true;
        });
    }

    /** Segments that ended before {@code cutoff} and wait for {@link #keep} or {@link #quiet}. */
    public List<Segment> undecided(long cutoff, int limit) {
        return query("WHERE s.undecided = 1 AND s.started_at + s.duration_ms < ? ORDER BY s.started_at LIMIT ?", cutoff, limit);
    }

    public void keep(long id, boolean upload) {
        database.transaction(s -> {
            if (upload) s.update("INSERT INTO segment_copy (segment_id, store, state) SELECT id, 'REMOTE', 'PENDING' FROM segment WHERE id = ? AND upload = 0", id);
            return s.update("UPDATE segment SET undecided = 0 WHERE id = ?", id);
        });
    }

    /** The kept segments that are uploaded only if there is a person, oldest first. They wait for {@link #decided}. */
    List<Segment> waitForPerson() {
        return query("WHERE s.upload = 1 AND s.undecided = 0 ORDER BY s.started_at");
    }

    /** @param wanted there is a person, or nobody knows. {@code uploads}: the uploads are on */
    void decided(long id, boolean wanted, boolean uploads) {
        database.transaction(s -> {
            if (s.update("UPDATE segment SET upload = ? WHERE id = ? AND upload = 1", (wanted ? Upload.YES : Upload.NO).ordinal(), id) == 0 || !wanted || !uploads) return 0;
            return s.update("INSERT INTO segment_copy (segment_id, store, state) VALUES (?, 'REMOTE', 'PENDING') ON CONFLICT DO NOTHING", id);
        });
    }

    /** There is no motion: the segment is deleted soon, and never uploaded. */
    public void quiet(long id) {
        update("UPDATE segment SET undecided = 2 WHERE id = ?", id);
    }

    /** Segments without motion that ended before {@code cutoff}. */
    public List<Segment> expiredQuiet(long cutoff, int limit) {
        return query("WHERE s.undecided = 2 AND s.started_at + s.duration_ms < ? ORDER BY s.started_at LIMIT ?", cutoff, limit);
    }

    public boolean exists(String relPath) {
        return !query("WHERE s.rel_path = ?", relPath).isEmpty();
    }

    public Optional<Segment> find(long id) {
        return query("WHERE s.id = ?", id).stream().findFirst();
    }

    /** The playable segments that overlap the period, oldest first. */
    public List<Segment> between(String cameraId, long from, long to) {
        return query("""
                WHERE s.camera_id = ? AND s.started_at < ? AND s.started_at + s.duration_ms > ?
                  AND\s""" + PLAYABLE + " ORDER BY s.started_at", cameraId, to, from);
    }

    /** The newest first: after an outage, the present matters more than the past. */
    public List<Segment> uploadsDue(long now, int limit) {
        return query("""
                JOIN segment_copy p ON p.segment_id = s.id
                WHERE p.store = 'REMOTE' AND p.state = 'PENDING' AND p.next_attempt_at <= ?
                ORDER BY s.started_at DESC LIMIT ?
                """, now, limit);
    }

    /** False if nobody wants the remote copy any more: the camera was removed during the upload. */
    public boolean uploaded(long id, String remoteKey, long lockedUntil) {
        return database.update("UPDATE segment_copy SET state = 'STORED', remote_key = ?, locked_until = ? WHERE segment_id = ? AND store = 'REMOTE'",
                remoteKey, lockedUntil, id) > 0;
    }

    /** Tries again after 5 s, 10 s, 20 s ... up to about 5 minutes. */
    public void uploadFailed(long id, long now) {
        update("""
                UPDATE segment_copy SET attempts = attempts + 1, next_attempt_at = ? + (5000 << min(attempts, 6))
                WHERE segment_id = ? AND store = 'REMOTE'
                """, now, id);
    }

    /** Local copies that ended before {@code cutoff}. A segment that still waits for its upload is not in the list. */
    public List<Segment> expiredLocal(long cutoff, int limit) {
        return query("""
                JOIN segment_copy l ON l.segment_id = s.id AND l.store = 'LOCAL'
                WHERE s.started_at + s.duration_ms < ?
                  AND NOT EXISTS (SELECT 1 FROM segment_copy p WHERE p.segment_id = s.id AND p.state = 'PENDING')
                  AND NOT (s.upload = 1 AND s.undecided = 0)
                ORDER BY s.started_at LIMIT ?
                """, cutoff, limit);
    }

    /** Remote copies that ended before {@code cutoff}, uploaded or not. Not those that are locked. */
    public List<Segment> expiredRemote(long cutoff, long now, int limit) {
        return query("""
                JOIN segment_copy r ON r.segment_id = s.id AND r.store = 'REMOTE'
                WHERE s.started_at + s.duration_ms < ? AND r.locked_until <= ? ORDER BY s.started_at LIMIT ?
                """, cutoff, now, limit);
    }

    /** Forgets one copy, and the segment itself with its last copy. */
    public void removeCopy(long id, String store) {
        update("DELETE FROM segment_copy WHERE segment_id = ? AND store = ?", id, store);
        update("DELETE FROM segment WHERE id = ? AND NOT EXISTS (SELECT 1 FROM segment_copy WHERE segment_id = segment.id)", id);
    }

    /** The removed cameras that ended before {@code cutoff} and whose recordings are not all deleted. */
    public List<String> removedCameras(long cutoff) {
        return database.query(rs -> rs.getString(1), "SELECT id FROM removed_camera WHERE removed_at < ?", cutoff);
    }

    /** The recordings of the camera that can be deleted now, in part or completely. */
    public List<Segment> deletable(String cameraId, long now, int limit) {
        return query("""
                WHERE s.camera_id = ? AND EXISTS (SELECT 1 FROM segment_copy c WHERE c.segment_id = s.id AND c.locked_until <= ?) LIMIT ?
                """, cameraId, now, limit);
    }

    /** Also remote photos. */
    public boolean hasRecordings(String cameraId) {
        return !database.query(rs -> 1, """
                SELECT 1 WHERE EXISTS (SELECT 1 FROM segment WHERE camera_id = ?1) OR EXISTS (SELECT 1 FROM photo_copy WHERE camera_id = ?1)
                """, cameraId).isEmpty();
    }

    /** The store refused to delete the copy: tries again after this time. */
    public void postpone(long id, long until) {
        update("UPDATE segment_copy SET locked_until = ? WHERE segment_id = ? AND store = 'REMOTE'", until, id);
    }

    /** {@code size}: of the recording, not of the object. */
    record Restored(RemoteName name, String remoteKey, long size) {
    }

    /**
     * Registers recordings that are only in the remote store.
     *
     * @param locked nobody knows until when: the store refuses to delete them as long as necessary
     * @return the number of those that were not known
     */
    int restore(List<Restored> found, boolean locked) {
        return database.transaction(s -> {
            int added = 0;
            for (Restored r : found) {
                RemoteName n = r.name();
                added += s.update("""
                        INSERT INTO segment (camera_id, rel_path, started_at, duration_ms, init_size, size, pcm_track, undecided)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 0) ON CONFLICT (rel_path) DO NOTHING
                        """, n.cameraId(), n.relPath(), n.startedAt(), n.durationMs(), n.initSize(), r.size(), n.pcmTrack());
                s.update("""
                        INSERT INTO segment_copy (segment_id, store, state, remote_key, locked_until)
                        SELECT id, 'REMOTE', 'STORED', ?, ? FROM segment WHERE rel_path = ? ON CONFLICT DO NOTHING
                        """, r.remoteKey(), locked ? 1 : 0, n.relPath());
            }
            return added;
        });
    }

    /** All recordings of the removed camera are deleted. */
    public void forgetCamera(String cameraId) {
        update("DELETE FROM removed_camera WHERE id = ?", cameraId);
    }

    /** Bytes per store, the remote one with its photos. {@code pending} is the part of the remote store that still waits for its upload. */
    public record Usage(long local, long remote, long pending) {
    }

    public Usage usage() {
        return database.query(rs -> new Usage(rs.getLong(1), rs.getLong(2), rs.getLong(3)), """
                SELECT sum(s.size) FILTER (WHERE c.store = 'LOCAL'),
                       ifnull(sum(s.size) FILTER (WHERE c.store = 'REMOTE' AND c.state = 'STORED'), 0)
                         + (SELECT ifnull(sum(size), 0) FROM photo_copy WHERE state = 'STORED'),
                       sum(s.size) FILTER (WHERE c.store = 'REMOTE' AND c.state = 'PENDING')
                FROM segment s JOIN segment_copy c ON c.segment_id = s.id
                """).getFirst();
    }

    /** Epoch milliseconds. */
    @Serdeable
    public record Period(long from, long to) {
    }

    /**
     * When a camera has playable recordings, oldest first, without the small holes between two segments.
     *
     * @param previous the end of the last recording before this time, at most its start. Null: there is none
     * @param next     the start of the first recording after this time. Null: there is none
     */
    @Serdeable
    public record Recorded(@Nullable Long previous, @Nullable Long next, List<Period> periods) {
    }

    /** Reads only the times: a day has more than 8000 segments. */
    public Recorded recorded(String cameraId, long from, long to) {
        String playable = " AND " + PLAYABLE + " ORDER BY s.started_at ";
        Database.Row<Period> row = rs -> new Period(rs.getLong(1), rs.getLong(1) + rs.getLong(2));
        String select = "SELECT s.started_at, s.duration_ms FROM segment s WHERE s.camera_id = ? AND s.started_at ";
        Period before = database.query(row, select + "< ?" + playable + "DESC LIMIT 1", cameraId, from).stream().findFirst().orElse(null);
        Period after = database.query(row, select + ">= ?" + playable + "LIMIT 1", cameraId, to).stream().findFirst().orElse(null);
        List<Period> periods = new ArrayList<>();
        if (before != null && before.to > from) periods.add(before);
        for (Period p : database.query(row, select + ">= ? AND s.started_at < ?" + playable, cameraId, from, to)) {
            Period last = periods.isEmpty() ? null : periods.getLast();
            if (last != null && p.from - last.to <= HOLE_MS) periods.set(periods.size() - 1, new Period(last.from, Math.max(last.to, p.to)));
            else periods.add(p);
        }
        return new Recorded(before == null ? null : Math.min(before.to, from), after == null ? null : after.from, periods);
    }

    /** {@code day}: 2026-12-24, in the time zone of the browser. {@code recordings}: in the remote store, with the photos. */
    @Serdeable
    public record DailyVolume(String day, String cameraId, long bytes, long recordings) {
    }

    /** The recordings in a store since a time, by the day in this time zone and the camera that recorded them. */
    public List<DailyVolume> dailyVolumes(String store, long since, ZoneId zone) {
        // SQLite knows no time zones by name. Each midnight is at a quarter of an hour in all of them.
        record Quarter(long start, String cameraId, long bytes, long recordings) {
        }
        List<Quarter> quarters = database.query(rs -> new Quarter(rs.getLong(1) * QUARTER_MS, rs.getString(2), rs.getLong(3), rs.getLong(4)), """
                SELECT at / 900000 AS quarter, camera_id, sum(size), count(*) FROM (
                    SELECT s.started_at AS at, s.camera_id, s.size
                    FROM segment s JOIN segment_copy c ON c.segment_id = s.id AND c.store = ?1 AND c.state = 'STORED'
                    UNION ALL SELECT taken_at, camera_id, size FROM photo_copy WHERE ?1 = 'REMOTE' AND state = 'STORED')
                WHERE at >= ?2 GROUP BY quarter, camera_id ORDER BY quarter, camera_id
                """, store, since);
        Map<List<String>, DailyVolume> days = new TreeMap<>(Comparator.comparing((List<String> k) -> k.get(0)).thenComparing(k -> k.get(1)));
        for (Quarter q : quarters) {
            String day = Instant.ofEpochMilli(q.start).atZone(zone).toLocalDate().toString();
            days.merge(List.of(day, q.cameraId), new DailyVolume(day, q.cameraId, q.bytes, q.recordings),
                    (a, b) -> new DailyVolume(day, q.cameraId, a.bytes + b.bytes, a.recordings + b.recordings));
        }
        return List.copyOf(days.values());
    }

    private void update(String sql, Object... args) {
        database.update(sql, args);
    }

    private List<Segment> query(String clause, Object... args) {
        return database.query(rs -> new Segment(rs.getLong("id"), rs.getString("camera_id"), rs.getString("rel_path"),
                rs.getLong("started_at"), rs.getLong("duration_ms"), rs.getLong("init_size"), rs.getLong("size"),
                rs.getInt("pcm_track"), rs.getBoolean("is_local"), rs.getBoolean("is_remote"),
                rs.getString("remote_key"), rs.getLong("locked_until")), SELECT + clause, args);
    }
}
