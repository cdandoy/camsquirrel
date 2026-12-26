package camsquirrel.camera;

import camsquirrel.Database;
import camsquirrel.SecretBox;
import camsquirrel.motion.Sensitivity;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

@Singleton
public class CameraRepository {
    private static final Logger LOG = LoggerFactory.getLogger(CameraRepository.class);
    private final Database database;
    private final SecretBox secrets;
    private final List<Camera> simulated;

    CameraRepository(Database database, SecretBox secrets, List<CameraConfig> configured,
                     @Value("${camsquirrel.simulated-camera:false}") boolean simulated,
                     @Value("${camsquirrel.simulated-camera-count:1}") int simulatedCount,
                     @Value("${camsquirrel.simulated-camera-port:8486}") int simulatedPort) {
        this.database = database;
        this.secrets = secrets;
        if (simulatedCount < 1 || simulatedCount > Camera.SIMULATED.size()) {
            throw new IllegalArgumentException("camsquirrel.simulated-camera-count must be from 1 to " + Camera.SIMULATED.size());
        }
        this.simulated = !simulated ? List.of() : IntStream.rangeClosed(1, simulatedCount)
                .mapToObj(i -> new Camera(Camera.SIMULATED.get(i - 1), "Simulated camera " + i, "127.0.0.1", simulatedPort, "/stream" + i,
                        null, null, true, null, Sensitivity.MEDIUM, Camera.RecordMode.MOTION, true, true))
                .toList();
        for (CameraConfig config : configured) importOnce(config.toCamera());
    }

    private void importOnce(Camera camera) {
        boolean imported = database.transaction(s -> {
            if (s.update("INSERT INTO camera_import (id) VALUES (?) ON CONFLICT DO NOTHING", camera.id()) == 0) return false;
            return s.update(INSERT + " ON CONFLICT DO NOTHING", values(camera)) == 1;
        });
        if (imported) LOG.info("Camera {} copied from the configuration file to the database", camera.id());
    }

    public List<Camera> all() {
        List<Camera> cameras = new ArrayList<>(database.query(this::map, "SELECT * FROM camera ORDER BY position, name COLLATE NOCASE, id"));
        cameras.addAll(simulated);
        return cameras;
    }

    public Optional<Camera> find(String id) {
        return all().stream().filter(c -> c.id().equals(id)).findFirst();
    }

    private static final String INSERT = """
            INSERT INTO camera (id, name, host, port, path, username, password, enabled, motion_path, motion_sensitivity, record_mode, record_sound, record, position)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, (SELECT coalesce(max(position), -1) + 1 FROM camera))""";

    /** Also true for a removed camera that still has recordings: a new camera must not lose or inherit them. */
    boolean isUsed(String id) {
        return !database.query(rs -> 1, """
                SELECT 1 WHERE EXISTS (SELECT 1 FROM camera WHERE id = ?1) OR EXISTS (SELECT 1 FROM segment WHERE camera_id = ?1)
                               OR EXISTS (SELECT 1 FROM removed_camera WHERE id = ?1)
                """, id).isEmpty();
    }

    public void insert(Camera camera) {
        database.update(INSERT, values(camera));
    }

    void update(Camera camera) {
        database.update("""
                UPDATE camera SET name = ?2, host = ?3, port = ?4, path = ?5, username = ?6, password = ?7, enabled = ?8,
                                  motion_path = ?9, motion_sensitivity = ?10, record_mode = ?11, record_sound = ?12, record = ?13
                WHERE id = ?1
                """, values(camera));
    }

    /** Ignores unknown cameras: another browser can have removed them. */
    void reorder(List<String> ids) {
        database.transaction(s -> {
            for (int i = 0; i < ids.size(); i++) s.update("UPDATE camera SET position = ? WHERE id = ?", i, ids.get(i));
            return null;
        });
    }

    /** Also cancels the uploads. The RecordingService then deletes the recordings. */
    void delete(String id) {
        database.transaction(s -> {
            s.update("INSERT INTO removed_camera (id, removed_at) VALUES (?, ?)", id, System.currentTimeMillis());
            s.update("""
                    DELETE FROM segment_copy WHERE store = 'REMOTE' AND state = 'PENDING'
                    AND segment_id IN (SELECT id FROM segment WHERE camera_id = ?)
                    """, id);
            // A new camera can get the same id later.
            s.update("DELETE FROM user_camera WHERE camera_id = ?", id);
            return s.update("DELETE FROM camera WHERE id = ?", id);
        });
    }

    private Object[] values(Camera c) {
        return new Object[]{c.id(), c.name(), c.host(), c.port(), c.path(), c.username(),
                c.password() == null ? null : secrets.encrypt(c.password()), c.enabled() ? 1 : 0,
                c.motionPath(), c.sensitivity().name(), c.recordMode().name(), c.recordSound() ? 1 : 0, c.record() ? 1 : 0};
    }

    private Camera map(ResultSet rs) throws SQLException {
        String password = rs.getString("password");
        return new Camera(rs.getString("id"), rs.getString("name"), rs.getString("host"), rs.getInt("port"), rs.getString("path"),
                rs.getString("username"), password == null ? null : secrets.decrypt(password), rs.getBoolean("enabled"),
                rs.getString("motion_path"), Sensitivity.valueOf(rs.getString("motion_sensitivity")),
                Camera.RecordMode.valueOf(rs.getString("record_mode")), rs.getBoolean("record_sound"), rs.getBoolean("record"));
    }
}
