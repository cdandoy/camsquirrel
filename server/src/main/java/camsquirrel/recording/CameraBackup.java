package camsquirrel.recording;

import camsquirrel.Database;
import camsquirrel.camera.Camera;
import camsquirrel.camera.CameraRepository;
import camsquirrel.motion.MotionZones;
import camsquirrel.motion.Sensitivity;
import camsquirrel.motion.Zone;
import camsquirrel.store.RemoteStorage;
import camsquirrel.store.VideoCipher;
import camsquirrel.store.VideoKeys;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Keeps an encrypted copy of the camera settings next to the recordings, so that another installation can show them. */
@Singleton
class CameraBackup {
    private static final Logger LOG = LoggerFactory.getLogger(CameraBackup.class);
    static final String NAME = "cameras.csq";
    private static final String UPLOADED = "camera-backup";
    /** A new copy after this time, so that one of them always has a lock. */
    private static final Duration REFRESH = Duration.ofDays(7);

    /** Without the password. {@code motionZones}: missing in the older copies. */
    @Serdeable
    record Saved(String id, String name, String host, int port, String path, @Nullable String username, @Nullable String motionPath,
                 Sensitivity sensitivity, Camera.RecordMode recordMode, boolean recordSound, boolean record,
                 @Nullable List<Zone> motionZones) {
        static Saved of(Camera c, @Nullable List<Zone> zones) {
            return new Saved(c.id(), c.name(), c.host(), c.port(), c.path(), c.username(), c.motionPath(), c.sensitivity(), c.recordMode(), c.recordSound(), c.record(), zones);
        }

        /** Switched off: it has no password. */
        Camera toCamera() {
            return new Camera(id, name, host, port, path, username, null, false, motionPath, sensitivity, recordMode, recordSound, record);
        }
    }

    /** {@code remoteDays}: how long the store keeps the recordings. */
    @Serdeable
    record Backup(int version, long remoteDays, List<Saved> cameras) {
    }

    private final CameraRepository cameras;
    private final MotionZones zones;
    private final RetentionSettings retention;
    private final RemoteStorage remote;
    private final VideoKeys keys;
    private final Database database;
    private final ObjectMapper json;

    CameraBackup(CameraRepository cameras, MotionZones zones, RetentionSettings retention, RemoteStorage remote, VideoKeys keys, Database database, ObjectMapper json) {
        this.cameras = cameras;
        this.zones = zones;
        this.retention = retention;
        this.remote = remote;
        this.keys = keys;
        this.database = database;
        this.json = json;
    }

    @Scheduled(fixedDelay = "30s", initialDelay = "20s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    synchronized void upload() {
        if (!remote.uploads()) return;
        Duration kept = retention.get().remote();
        Map<String, List<Zone>> allZones = zones.all();
        Backup backup = new Backup(1, kept.toDays(), cameras.all().stream().filter(c -> !c.readOnly()).map(c -> Saved.of(c, allZones.get(c.id()))).toList());
        // An empty list would replace the copy that a new installation wants to restore.
        if (backup.cameras().isEmpty()) return;
        try {
            byte[] content = json.writeValueAsBytes(backup);
            VideoKeys.Key key = keys.current();
            Instant now = Instant.now();
            String state = Arrays.hashCode(content) + " " + key.id() + " " + remote.place() + " " + remote.locks() + " " + now.toEpochMilli() / REFRESH.toMillis();
            if (database.query(rs -> rs.getString(1), "SELECT value FROM setting WHERE name = ?", UPLOADED).contains(state)) return;
            if (!keys.forEncryption().id().equals(key.id())) return; // A restore has just changed it.
            remote.lock().lock();
            try {
                remote.put(RemoteName.folder(key) + NAME, VideoCipher.encrypt(key, NAME, content), remote.locks() ? now.plus(kept).plus(REFRESH) : null);
            } finally {
                remote.lock().unlock();
            }
            database.update("INSERT INTO setting (name, value) VALUES (?, ?) ON CONFLICT (name) DO UPDATE SET value = excluded.value", UPLOADED, state);
        } catch (IOException e) {
            LOG.warn("Cannot save the camera settings in the remote store, will retry: {}", e.getMessage());
        }
    }

    void restore(Saved camera) {
        cameras.insert(camera.toCamera());
        zones.set(camera.id(), camera.motionZones());
    }

    Backup read(VideoKeys.Key key) throws IOException {
        return json.readValue(VideoCipher.decrypt(key, NAME, remote.read(RemoteName.folder(key) + NAME)), Backup.class);
    }
}
