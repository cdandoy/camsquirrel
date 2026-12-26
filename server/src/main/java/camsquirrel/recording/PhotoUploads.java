package camsquirrel.recording;

import camsquirrel.Database;
import camsquirrel.recognition.RecognitionState;
import camsquirrel.recognition.Thing;
import camsquirrel.store.RemoteStore;
import camsquirrel.store.VideoCipher;
import camsquirrel.store.VideoKeys;
import io.micronaut.context.annotation.Value;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** The remote copies of the photos: chosen with the rules of the time of the photo, uploaded, restored and deleted. */
@Singleton
public class PhotoUploads {
    private static final Logger LOG = LoggerFactory.getLogger(PhotoUploads.class);
    private static final int BATCH = 200;
    private static final long DAY_MS = Duration.ofDays(1).toMillis();

    private record Waiting(long photoId, String cameraId, long takenAt, long everyMs, boolean onlyPeople, @Nullable Long eventId, @Nullable String objects) {
    }

    private record Due(long photoId, String cameraId, long takenAt, @Nullable Long eventStartedAt, @Nullable String objects) {
    }

    private record Old(long photoId, @Nullable String remoteKey, long lockedUntil) {
    }

    /** An object of the store. {@code size}: of the object. */
    record Restored(PhotoName name, String remoteKey, long size) {
    }

    private final Database database;
    private final RemoteStore remote;
    private final VideoKeys keys;
    private final RetentionSettings retention;
    private final PersonFilter people;
    private final RecognitionState recognition;
    private final Path root;
    private final Clock clock;

    @Inject
    PhotoUploads(Database database, RemoteStore remote, VideoKeys keys, RetentionSettings retention, PersonFilter people,
                 RecognitionState recognition, @Value("${camsquirrel.data-dir}") String dataDir) {
        this(database, remote, keys, retention, people, recognition, Path.of(dataDir).toAbsolutePath().normalize().resolve("photos"), Clock.systemUTC());
    }

    PhotoUploads(Database database, RemoteStore remote, VideoKeys keys, RetentionSettings retention, PersonFilter people,
                 RecognitionState recognition, Path root, Clock clock) {
        this.database = database;
        this.remote = remote;
        this.keys = keys;
        this.retention = retention;
        this.people = people;
        this.recognition = recognition;
        this.root = root;
        this.clock = clock;
    }

    /** Chooses the photos to upload, when it is known what they show. */
    @Scheduled(fixedDelay = "2s", initialDelay = "10s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void decide() {
        List<Waiting> waiting = database.query(rs -> new Waiting(rs.getLong("photo_id"), rs.getString("camera_id"), rs.getLong("taken_at"), rs.getLong("every_ms"),
                rs.getBoolean("only_people"), rs.getObject("event_id") == null ? null : rs.getLong("event_id"), rs.getString("objects")), """
                SELECT c.*, p.event_id, p.objects FROM photo_copy c LEFT JOIN photo p ON p.id = c.photo_id
                WHERE c.state = 'WAITING' ORDER BY c.taken_at
                """);
        Map<Long, PersonFilter.Result> motions = new HashMap<>();
        for (Waiting w : waiting) {
            if (w.eventId() == null) {
                forget(w.photoId());
                continue;
            }
            if (w.objects() == null && !recognition.isOff() && clock.millis() < w.takenAt() + PersonFilter.PATIENCE_MS) continue;
            if (w.onlyPeople()) {
                PersonFilter.Result result = motions.computeIfAbsent(w.eventId(), people::of);
                if (result == PersonFilter.Result.OPEN) continue;
                if (result == PersonFilter.Result.NOBODY) {
                    forget(w.photoId());
                    continue;
                }
            }
            boolean regular = w.everyMs() == 0 || !exists("""
                    SELECT 1 FROM photo_copy WHERE camera_id = ? AND taken_at > ? AND taken_at < ? AND state <> 'WAITING' AND regular = 1
                    """, w.cameraId(), w.takenAt() - w.everyMs(), w.takenAt() + w.everyMs());
            if (regular || isFirstPerson(w)) {
                database.update("UPDATE photo_copy SET state = 'PENDING', regular = ? WHERE photo_id = ?", regular ? 1 : 0, w.photoId());
            } else {
                forget(w.photoId());
            }
        }
    }

    private boolean isFirstPerson(Waiting w) {
        return things(w.objects()).contains(Thing.PERSON) && !exists("""
                SELECT 1 FROM photo_copy c JOIN photo p ON p.id = c.photo_id
                WHERE p.event_id = ? AND c.state <> 'WAITING' AND p.objects LIKE '%PERSON%'
                """, w.eventId());
    }

    private boolean exists(String sql, Object... args) {
        return !database.query(rs -> 1, sql, args).isEmpty();
    }

    private void forget(long photoId) {
        database.update("DELETE FROM photo_copy WHERE photo_id = ?", photoId);
    }

    private static Set<Thing> things(@Nullable String objects) {
        return objects == null || objects.isEmpty() ? Set.of() : Arrays.stream(objects.split(",")).map(Thing::valueOf).collect(Collectors.toSet());
    }

    private Path file(String cameraId, long takenAt) {
        return root.resolve(cameraId).resolve(takenAt + ".jpg");
    }

    /** The newest one first, like the recordings. */
    @Scheduled(fixedDelay = "1s", initialDelay = "2s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void upload() {
        while (remote.uploads()) {
            Due d = database.query(rs -> new Due(rs.getLong("photo_id"), rs.getString("camera_id"), rs.getLong("taken_at"),
                    rs.getObject("started_at") == null ? null : rs.getLong("started_at"), rs.getString("objects")), """
                    SELECT c.*, p.objects, e.started_at FROM photo_copy c LEFT JOIN photo p ON p.id = c.photo_id LEFT JOIN motion_event e ON e.id = p.event_id
                    WHERE c.state = 'PENDING' AND c.next_attempt_at <= ? ORDER BY c.taken_at DESC LIMIT 1
                    """, clock.millis()).stream().findFirst().orElse(null);
            if (d == null) return;
            Path file = file(d.cameraId(), d.takenAt());
            if (d.eventStartedAt() == null || !Files.exists(file)) {
                // It is deleted, or it was only at the place of an earlier store.
                forget(d.photoId());
                database.update("DELETE FROM photo WHERE id = ?", d.photoId());
                continue;
            }
            remote.lock().lock();
            try {
                if (!remote.uploads()) return;
                VideoKeys.Key key = keys.forEncryption();
                String name = new PhotoName(d.cameraId(), d.takenAt(), d.eventStartedAt(), things(d.objects())).text(key);
                String object = RemoteName.folder(key) + name;
                long expires = d.takenAt() + retention.get().remote().toMillis();
                boolean locked = remote.locks() && expires > clock.millis() + 5_000;
                byte[] content = VideoCipher.encrypt(key, name, Files.readAllBytes(file));
                remote.put(object, content, locked ? Instant.ofEpochMilli(expires) : null);
                if (database.update("UPDATE photo_copy SET state = 'STORED', remote_key = ?, size = ?, locked_until = ? WHERE photo_id = ?",
                        object, content.length, locked ? expires : 0, d.photoId()) == 0) remote.delete(object);
            } catch (IOException e) {
                LOG.warn("Upload of a photo of {} failed, will retry: {}", d.cameraId(), e.getMessage());
                database.update("UPDATE photo_copy SET attempts = attempts + 1, next_attempt_at = ? + (5000 << min(attempts, 6)) WHERE photo_id = ?", clock.millis(), d.photoId());
                return;
            } finally {
                remote.lock().unlock();
            }
        }
    }

    /** Deletes the copies whose time is over, and those of the removed cameras. */
    @Scheduled(fixedDelay = "15s", initialDelay = "5s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void applyRetention() {
        List<Old> old;
        do {
            long now = clock.millis();
            old = database.query(rs -> new Old(rs.getLong("photo_id"), rs.getString("remote_key"), rs.getLong("locked_until")), """
                    SELECT * FROM photo_copy WHERE locked_until <= ? AND (taken_at < ? OR camera_id IN (SELECT id FROM removed_camera))
                    ORDER BY taken_at LIMIT ?
                    """, now, now - retention.get().remote().toMillis(), BATCH);
            for (Old o : old) {
                remote.lock().lock();
                try {
                    if (o.remoteKey() != null && remote.configured()) remote.delete(o.remoteKey());
                    forget(o.photoId());
                } catch (IOException e) {
                    LOG.warn("Cannot delete the remote copy of a photo: {}", e.getMessage());
                    if (o.lockedUntil() == 0) return;
                    // Probably still locked: after a restore, nobody knows until when.
                    database.update("UPDATE photo_copy SET locked_until = ? WHERE photo_id = ?", now + DAY_MS, o.photoId());
                } finally {
                    remote.lock().unlock();
                }
            }
        } while (old.size() == BATCH);
    }

    /** Downloads a photo that is only in the store, and keeps it as a local one. False if there is no copy. */
    public boolean fetch(long photoId, Path file) throws IOException {
        String key = database.query(rs -> rs.getString(1), "SELECT remote_key FROM photo_copy WHERE photo_id = ? AND state = 'STORED'", photoId)
                .stream().findFirst().orElse(null);
        if (key == null || !remote.configured()) return false;
        byte[] content = VideoCipher.decrypt(keys, RemoteName.inFolder(key), remote.read(key));
        Files.createDirectories(file.getParent());
        Path unfinished = Files.createTempFile(file.getParent(), "photo", ".tmp");
        try {
            Files.write(unfinished, content);
            Files.move(unfinished, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(unfinished);
        }
        return true;
    }

    /**
     * Registers photos that are only in the store, after the motions of the recordings. A photo outside them gets its own motion.
     *
     * @return the number of those that were not known
     */
    int restore(List<Restored> found, boolean locked) {
        return database.transaction(s -> {
            int added = 0;
            for (Restored r : found) {
                PhotoName n = r.name();
                List<Long> known = s.query(rs -> rs.getLong(1), "SELECT id FROM photo WHERE camera_id = ? AND taken_at = ?", n.cameraId(), n.takenAt());
                long id;
                if (known.isEmpty()) {
                    // Restored motions get no new photos: next_photo_at and next_sample_at are after the end.
                    List<Long> events = s.query(rs -> rs.getLong(1), """
                            SELECT id FROM motion_event WHERE camera_id = ?1 AND (started_at = ?3 OR started_at <= ?2 AND ended_at >= ?2) ORDER BY started_at = ?3 DESC LIMIT 1
                            """, n.cameraId(), n.takenAt(), n.eventStartedAt());
                    if (events.isEmpty()) {
                        s.update("INSERT INTO motion_event (camera_id, started_at, ended_at, next_photo_at, next_sample_at) VALUES (?1, ?2, ?3, ?3 + 1, ?3 + 1)",
                                n.cameraId(), n.eventStartedAt(), n.takenAt());
                        events = s.query(rs -> rs.getLong(1), "SELECT last_insert_rowid()");
                    } else {
                        s.update("UPDATE motion_event SET ended_at = ?2, next_photo_at = ?2 + 1, next_sample_at = ?2 + 1 WHERE id = ?1 AND ended_at < ?2", events.getFirst(), n.takenAt());
                    }
                    s.update("INSERT INTO photo (event_id, camera_id, taken_at, objects) VALUES (?, ?, ?, ?)", events.getFirst(), n.cameraId(), n.takenAt(), Thing.names(n.things()));
                    id = s.query(rs -> rs.getLong(1), "SELECT last_insert_rowid()").getFirst();
                    added++;
                } else {
                    id = known.getFirst();
                }
                s.update("""
                        INSERT INTO photo_copy (photo_id, camera_id, taken_at, state, remote_key, size, locked_until) VALUES (?, ?, ?, 'STORED', ?, ?, ?)
                        ON CONFLICT DO NOTHING
                        """, id, n.cameraId(), n.takenAt(), r.remoteKey(), r.size(), locked ? 1 : 0);
            }
            return added;
        });
    }
}
