package camsquirrel.recording;

import camsquirrel.Database;
import camsquirrel.camera.Camera;
import camsquirrel.camera.CameraRepository;
import camsquirrel.motion.MotionEvents;
import camsquirrel.motion.Sensitivity;
import camsquirrel.recognition.RecognitionState;
import camsquirrel.recognition.RecognitionTestAccess;
import camsquirrel.recognition.Thing;
import camsquirrel.store.FakeS3;
import camsquirrel.store.VideoKeys;
import io.micronaut.context.ApplicationContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PhotoUploadsTest {
    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    Path dir;
    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    Path fresh;
    private FakeS3 s3;
    private ApplicationContext context;
    private Database database;
    private PhotoUploads uploads;
    private final long start = System.currentTimeMillis() - Duration.ofMinutes(10).toMillis();

    @BeforeEach
    void setUp() throws IOException {
        s3 = new FakeS3();
        open(dir);
    }

    @AfterEach
    void tearDown() {
        context.close();
        s3.close();
    }

    private void open(Path folder) throws IOException {
        context = ApplicationContext.run(Map.of("camsquirrel.data-dir", folder.toString(), "camsquirrel.media.binary", "no-mediamtx", "micronaut.scheduling.enabled", false));
        s3.use(context);
        database = context.getBean(Database.class);
        uploads = context.getBean(PhotoUploads.class);
    }

    /** A motion that has ended. All its pictures are analyzed. */
    private void motion(long id, long from, long to) {
        database.update("INSERT INTO motion_event (id, camera_id, started_at, ended_at, next_photo_at, next_sample_at) VALUES (?1, 'door', ?2, ?3, ?3 + 1, ?3 + 1)", id, start + from, start + to);
    }

    /** As PhotoService does it with the rules. */
    private void photo(long event, long at, String objects, long everyMs, boolean onlyPeople) throws IOException {
        Path file = dir.resolve("photos/door/" + (start + at) + ".jpg");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "photo " + at);
        database.update("INSERT INTO photo (event_id, camera_id, taken_at, objects) VALUES (?, 'door', ?, ?)", event, start + at, objects);
        database.update("INSERT INTO photo_copy (photo_id, camera_id, taken_at, state, every_ms, only_people) SELECT max(id), 'door', ?, 'WAITING', ?, ? FROM photo",
                start + at, everyMs, onlyPeople ? 1 : 0);
    }

    private List<Long> uploaded() {
        uploads.decide();
        uploads.upload();
        List<Long> times = new ArrayList<>(database.query(rs -> rs.getLong(1) - start, "SELECT taken_at FROM photo_copy WHERE state = 'STORED' ORDER BY taken_at"));
        assertEquals(times.size(), s3.objects.size());
        return times;
    }

    private int waiting() {
        return database.query(rs -> rs.getInt(1), "SELECT count(*) FROM photo_copy WHERE state = 'WAITING'").getFirst();
    }

    @Test
    void uploadsAtMostOnePhotoInTheIntervalAlsoBetweenTwoMotions() throws IOException {
        motion(1, 0, 11_000);
        motion(2, 13_000, 19_000);
        for (long at : List.of(0L, 5_000L, 7_000L, 10_000L)) photo(1, at, at == 7_000 ? "PET" : "", 5_000, false);
        for (long at : List.of(13_000L, 18_000L)) photo(2, at, "", 5_000, false);
        assertEquals(List.of(0L, 5_000L, 10_000L, 18_000L), uploaded());
        assertEquals(0, waiting());
    }

    @Test
    void theFirstPhotoWithAPersonIsAlwaysUploaded() throws IOException {
        motion(1, 0, 11_000);
        photo(1, 0, "", 5_000, false);
        photo(1, 3_000, "PERSON", 5_000, false);
        photo(1, 4_000, "PERSON,PET", 5_000, false);
        photo(1, 5_000, "PERSON", 5_000, false);
        assertEquals(List.of(0L, 3_000L, 5_000L), uploaded());
    }

    @Test
    void uploadsAllPhotosWithTheVideo() throws IOException {
        motion(1, 0, 11_000);
        for (long at : List.of(0L, 1_000L, 2_000L)) photo(1, at, "", 0, false);
        assertEquals(List.of(0L, 1_000L, 2_000L), uploaded());
    }

    @Test
    void uploadsOnlyTheMotionsWithAPerson() throws IOException {
        motion(1, 0, 11_000);
        motion(2, 30_000, 41_000);
        photo(1, 0, "PET", 0, true);
        photo(2, 30_000, "", 0, true);
        photo(2, 40_000, "PERSON", 0, true);
        assertEquals(List.of(30_000L, 40_000L), uploaded());
        assertEquals(0, waiting());
    }

    @Test
    void waitsForTheRecognitionUnlessItDoesNotWork() throws IOException {
        motion(1, 0, 11_000);
        photo(1, 0, null, 5_000, true);
        assertEquals(List.of(), uploaded());
        assertEquals(1, waiting());
        RecognitionTestAccess.turnOff(context.getBean(RecognitionState.class));
        assertEquals(List.of(0L), uploaded());
    }

    @Test
    void retriesAndDeletesWithTheRetention() throws IOException {
        motion(1, 0, 11_000);
        photo(1, 0, "", 0, false);
        s3.refusal = "InternalError";
        assertEquals(List.of(), uploaded());
        s3.refusal = null;
        assertEquals(List.of(), uploaded(), "not at once");
        database.update("UPDATE photo_copy SET next_attempt_at = 0");
        assertEquals(List.of(0L), uploaded());
        assertEquals(1, context.getBean(SegmentRepository.class).dailyVolumes("REMOTE", 0, java.time.ZoneOffset.UTC).getFirst().recordings());
        uploads.applyRetention();
        assertEquals(1, s3.objects.size());
        database.update("UPDATE photo_copy SET taken_at = taken_at - ?", Duration.ofDays(31).toMillis());
        uploads.applyRetention();
        assertTrue(s3.objects.isEmpty());
    }

    @Test
    void aRemovedCameraIsForgottenOnlyWithoutRemotePhotos() throws IOException {
        motion(1, 0, 11_000);
        photo(1, 0, "", 0, false);
        assertEquals(List.of(0L), uploaded());
        database.update("INSERT INTO removed_camera (id, removed_at) VALUES ('door', 0)");
        SegmentRepository segments = context.getBean(SegmentRepository.class);
        context.getBean(RecordingService.class).purgeRemovedCameras();
        assertEquals(1, segments.removedCameras(Long.MAX_VALUE).size());
        uploads.applyRetention();
        assertTrue(s3.objects.isEmpty());
        context.getBean(RecordingService.class).purgeRemovedCameras();
        assertTrue(segments.removedCameras(Long.MAX_VALUE).isEmpty());
    }

    @Test
    void theStoreAndTheCodeRestoreThePhotos() throws Exception {
        context.getBean(CameraRepository.class).insert(new Camera("door", "Front door", "10.0.0.5", 554, "/stream1", null, null, true, null,
                Sensitivity.HIGH, Camera.RecordMode.ALL, true, true));
        motion(1, 0, 11_000);
        photo(1, 0, "", 5_000, false);
        photo(1, 5_000, "PERSON,CAR", 5_000, false);
        assertEquals(List.of(0L, 5_000L), uploaded());
        s3.objects.forEach((name, content) -> {
            assertFalse(name.contains("PERSON"), name);
            assertFalse(new String(content, StandardCharsets.ISO_8859_1).contains("photo"), name);
        });
        String code = context.getBean(VideoKeys.class).current().code();
        context.close();

        open(fresh);
        RestoreService restore = context.getBean(RestoreService.class);
        for (int i = 0; i < 2; i++) {
            restore.start(code);
            while (restore.state().running()) Thread.sleep(20);
            assertNull(restore.state().error());
            assertEquals(i == 0 ? 2 : 0, restore.state().photos());
        }
        List<MotionEvents.Event> events = context.getBean(MotionEvents.class).between("door", 0, Long.MAX_VALUE, 10);
        assertEquals(1, events.size());
        MotionEvents.Event event = events.getFirst();
        assertEquals(start, event.startedAt());
        assertFalse(event.video());
        assertEquals(List.of(List.of(), List.of(Thing.PERSON, Thing.CAR)), event.photos().stream().map(MotionEvents.Photo::things).toList());
        Path file = fresh.resolve("photos/door/x.jpg");
        assertTrue(uploads.fetch(event.photos().get(1).id(), file));
        assertEquals("photo 5000", Files.readString(file));
        assertFalse(uploads.fetch(99, file));
    }

    @Test
    void theNameHidesWhatThePhotoShows() {
        VideoKeys.Key key = context.getBean(VideoKeys.class).current();
        for (Set<Thing> things : List.of(Set.<Thing>of(), Set.of(Thing.PET), Set.of(Thing.values()))) {
            PhotoName name = new PhotoName("door-2", start, start - 5, things);
            assertEquals(name, PhotoName.parse(key, name.text(key)).orElseThrow());
            assertTrue(RemoteName.parse(name.text(key)).isEmpty());
        }
    }
}
