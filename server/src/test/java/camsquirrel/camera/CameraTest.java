package camsquirrel.camera;

import camsquirrel.Database;
import camsquirrel.SecretBox;
import camsquirrel.camera.CameraController.CameraInput;
import camsquirrel.motion.Sensitivity;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CameraTest {
    private static final CameraConfig HALL = new CameraConfig("hall", "Hall", "10.0.0.5", 554, "/stream1", "me", "p@ss/1", "/stream2");

    @TempDir
    Path dir;
    private HikariDataSource dataSource;
    private Database database;

    @BeforeEach
    void setUp() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + dir.resolve("test.db") + "?foreign_keys=on");
        dataSource = new HikariDataSource(config);
        Flyway.configure().dataSource(dataSource).load().migrate();
        database = new Database(dataSource);
    }

    @AfterEach
    void tearDown() {
        dataSource.close();
    }

    private CameraRepository repository(CameraConfig... configured) throws IOException {
        return new CameraRepository(database, new SecretBox(dir.toString()), List.of(configured), false, 1, 8486);
    }

    @Test
    void importsACameraOfTheFileOnlyOnce() throws IOException {
        CameraRepository first = repository(HALL);
        assertEquals("rtsp://me:p%40ss%2F1@10.0.0.5:554/stream1", first.find("hall").orElseThrow().rtspUrl());
        first.delete("hall");
        assertTrue(repository(HALL).all().isEmpty());
    }

    @Test
    void storesThePasswordEncrypted() throws IOException {
        repository(HALL);
        String stored = database.query(rs -> rs.getString(1), "SELECT password FROM camera").getFirst();
        assertFalse(stored.contains("p@ss"));
        assertEquals("p@ss/1", repository().find("hall").orElseThrow().password());
    }

    @Test
    void addsTheSimulatedCamerasOnlyWithTheOption() throws IOException {
        assertTrue(repository().all().isEmpty());
        List<Camera> cameras = simulated(3);
        assertEquals(List.of("simulated", "simulated2", "simulated3"), cameras.stream().map(Camera::id).toList());
        assertEquals(List.of("/stream1", "/stream2", "/stream3"), cameras.stream().map(Camera::path).toList());
        assertTrue(cameras.stream().allMatch(c -> c.port() == 3107 && c.readOnly()));
        assertEquals(cameras.subList(0, 2), simulated(2));
        assertThrows(IllegalArgumentException.class, () -> simulated(4));
    }

    private List<Camera> simulated(int count) throws IOException {
        return new CameraRepository(database, new SecretBox(dir.toString()), List.of(), true, count, 3107).all();
    }

    @Test
    void savesAnEditedCamera() throws IOException {
        CameraRepository repository = repository(HALL);
        Camera edited = new Camera("hall", "Entry", "10.0.0.6", 8554, "/a", null, null, false,
                null, Sensitivity.OFF, Camera.RecordMode.ALL, false, false);
        repository.update(edited);
        assertEquals(edited, repository.find("hall").orElseThrow());
    }

    private static Camera camera(String id) {
        return new Camera(id, id, "10.0.0.6", 554, "/a", null, null, true, null, Sensitivity.OFF, Camera.RecordMode.ALL, false, false);
    }

    private static List<String> ids(CameraRepository repository) {
        return repository.all().stream().map(Camera::id).toList();
    }

    @Test
    void keepsTheOrderOfTheUser() throws IOException {
        CameraRepository repository = repository();
        for (String id : List.of("c", "a", "b")) repository.insert(camera(id));
        assertEquals(List.of("c", "a", "b"), ids(repository), "a new camera is the last one");
        repository.reorder(List.of("b", "removed", "c", "a"));
        repository.update(camera("c"));
        assertEquals(List.of("b", "c", "a"), ids(repository));
        repository.insert(camera("0"));
        assertEquals(List.of("b", "c", "a", "0"), ids(repository()));
    }

    @Test
    void anEmptyPasswordFieldKeepsTheStoredPassword() {
        CameraInput same = new CameraInput("Hall", "10.0.0.5", 554, "/stream1", "me", null, true, null, null, null, null, null);
        assertEquals("old", CameraController.validate("hall", same, "old").password());
        CameraInput noLogin = new CameraInput("Hall", "10.0.0.5", 554, "/stream1", " ", null, true, null, null, null, null, null);
        assertNull(CameraController.validate("hall", noLogin, "old").password());
    }

    @Test
    void refusesInvalidInput() {
        for (CameraInput in : List.of(
                new CameraInput(" ", "10.0.0.5", 554, "/", null, null, true, null, null, null, null, null),
                new CameraInput("Hall", "10.0.0.5/evil", 554, "/", null, null, true, null, null, null, null, null),
                new CameraInput("Hall", "user@host", 554, "/", null, null, true, null, null, null, null, null),
                new CameraInput("Hall", "10.0.0.5", 0, "/", null, null, true, null, null, null, null, null),
                new CameraInput("Hall", "10.0.0.5", 554, "stream1", null, null, true, null, null, null, null, null))) {
            assertThrows(IllegalArgumentException.class, () -> CameraController.validate("x", in, null), in.toString());
        }
    }

    @Test
    void recordingOnlyMotionNeedsTheDetection() {
        CameraInput in = new CameraInput("Hall", "10.0.0.5", 554, "/stream1", null, null, true, "/stream2", Sensitivity.OFF, Camera.RecordMode.MOTION, null, null);
        assertThrows(IllegalArgumentException.class, () -> CameraController.validate("hall", in, null));
    }

    @Test
    void makesAnIdFromTheName() {
        assertEquals("entree-du-garage", CameraController.slug("Entrée du garage !"));
        assertEquals("camera", CameraController.slug("玄関"));
    }
}
