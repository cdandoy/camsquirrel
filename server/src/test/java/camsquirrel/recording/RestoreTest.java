package camsquirrel.recording;

import camsquirrel.Database;
import camsquirrel.InputException;
import camsquirrel.camera.Camera;
import camsquirrel.camera.CameraRepository;
import camsquirrel.motion.MotionEvents;
import camsquirrel.motion.MotionZones;
import camsquirrel.motion.Zone;
import camsquirrel.motion.Sensitivity;
import camsquirrel.store.FakeS3;
import camsquirrel.store.VideoKeys;
import io.micronaut.context.ApplicationContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Someone steals the computer. Only the store and the recovery code are left. */
class RestoreTest {
    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    Path stolen;
    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    Path fresh;
    private FakeS3 s3;
    private ApplicationContext context;
    private final long start = System.currentTimeMillis() / 1000 - 40 * 86400;

    @BeforeEach
    void setUp() throws IOException {
        s3 = new FakeS3();
    }

    @AfterEach
    void tearDown() {
        context.close();
        s3.close();
    }

    private void open(Path dir) throws IOException {
        context = ApplicationContext.run(Map.of("camsquirrel.data-dir", dir.toString(), "camsquirrel.media.binary", "no-mediamtx", "micronaut.scheduling.enabled", false));
        s3.use(context);
    }

    private <T> T bean(Class<T> type) {
        return context.getBean(type);
    }

    private void record(Path dir, String camera, long second) throws IOException {
        Path file = dir.resolve("recordings/" + camera + "/2026-01-01/" + second + "-500000.mp4");
        Files.createDirectories(file.getParent());
        Files.write(file, Fmp4InfoTest.sample());
        bean(RecordingService.class).register(file);
    }

    private RestoreService.State restore(String code) throws InterruptedException {
        RestoreService service = bean(RestoreService.class);
        service.start(code);
        while (service.state().running()) Thread.sleep(20);
        assertNull(service.state().error());
        assertTrue(service.state().done());
        return service.state();
    }

    private static final List<Zone> ZONES = List.of(new Zone(List.of(new Zone.Point(0, 0), new Zone.Point(0.5, 0.25), new Zone.Point(0, 1))));

    @Test
    void theStoreAndTheCodeAreEnough() throws Exception {
        open(stolen);
        bean(RetentionSettings.class).set(new RetentionSettings.Retention(Duration.ofHours(1), Duration.ofDays(60), Duration.ofDays(60)));
        bean(CameraRepository.class).insert(new Camera("door", "Front door", "10.0.0.5", 554, "/stream1", "me", "camera-password", true, null,
                Sensitivity.HIGH, Camera.RecordMode.ALL, true, true));
        bean(MotionZones.class).set("door", ZONES);
        bean(MotionEvents.class).restore("door", start * 1000 + 1000, start * 1000 + 6000);
        record(stolen, "door", start);
        record(stolen, "door", start + 4);
        record(stolen, "door", start + 100);
        record(stolen, "gone", start + 200); // Without settings in the copy.
        bean(RecordingService.class).upload();
        bean(CameraBackup.class).upload();
        assertFalse(bean(Database.class).query(rs -> rs.getString(1), "SELECT value FROM setting").toString().contains("secret-of-s3"));
        String code = bean(VideoKeys.class).current().code();
        SegmentRepository old = bean(SegmentRepository.class);
        Segment first = old.between("door", 0, Long.MAX_VALUE).getFirst();
        byte[] video = Files.readAllBytes(stolen.resolve("recordings/" + first.relPath()));
        assertEquals(5, s3.objects.size());
        s3.objects.forEach((name, content) -> {
            String text = new String(content, java.nio.charset.StandardCharsets.ISO_8859_1);
            assertFalse(text.contains("moov") || text.contains("Front door") || text.contains("10.0.0.5"), name);
        });
        context.close();

        open(fresh);
        String wrong = bean(VideoKeys.class).current().code();
        assertTrue(assertThrows(InputException.class, () -> bean(RestoreService.class).start(wrong)).getMessage().contains("no recordings for this recovery code"));
        RestoreService.State state = restore(code);
        assertEquals(4, state.recordings());
        assertEquals(2, state.cameras());

        Camera door = bean(CameraRepository.class).find("door").orElseThrow();
        assertEquals("Front door", door.name());
        assertFalse(door.enabled());
        assertNull(door.password());
        assertEquals(ZONES, bean(MotionZones.class).of("door"));
        assertEquals(List.of(), bean(MotionZones.class).of("gone"));
        assertEquals("gone", bean(CameraRepository.class).find("gone").orElseThrow().name());

        bean(RecordingService.class).applyRetention();
        List<Segment> segments = bean(SegmentRepository.class).between("door", 0, Long.MAX_VALUE);
        assertEquals(3, segments.size());
        Segment s = segments.getFirst();
        assertEquals(List.of(first.startedAt(), first.durationMs(), first.initSize(), first.size(), (long) first.pcmTrack()),
                List.of(s.startedAt(), s.durationMs(), s.initSize(), s.size(), (long) s.pcmTrack()));
        RecordingService.Content content = bean(RecordingService.class).read(s, 0, (int) s.size());
        assertEquals("remote", content.source());
        assertArrayEquals(video, content.bytes());

        List<MotionEvents.Event> events = bean(MotionEvents.class).between("door", 0, Long.MAX_VALUE, 10);
        assertEquals(1, events.size(), "two recordings that follow each other are one motion");
        assertEquals(first.startedAt(), events.getFirst().startedAt());

        assertEquals(List.of(code), bean(VideoKeys.class).all().stream().map(VideoKeys.Key::code).toList(), "only the code that the user has");
        assertEquals(0, restore(code).recordings());
        assertEquals(1, bean(MotionEvents.class).between("door", 0, Long.MAX_VALUE, 10).size());
    }
}
