package camsquirrel.motion;

import camsquirrel.Database;
import camsquirrel.recognition.RecognitionTestAccess;
import camsquirrel.recognition.Thing;
import camsquirrel.recording.RecordingService;
import camsquirrel.recording.UploadRules;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PhotoServiceTest {
    private static final long START = 1_800_000_000_000L;

    @TempDir
    Path dir;
    private HikariDataSource dataSource;
    private Database database;
    private MotionEvents events;
    /** The recordings are complete until this time. */
    private long recordedUntil = START;
    private boolean broken;

    @BeforeEach
    void setUp() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + dir.resolve("test.db"));
        dataSource = new HikariDataSource(config);
        Flyway.configure().dataSource(dataSource).load().migrate();
        database = new Database(dataSource);
        events = new MotionEvents(database);
    }

    @AfterEach
    void tearDown() {
        dataSource.close();
    }

    private PhotoService service(long now) {
        PhotoService.Recordings recordings = (cameraId, time) ->
                time < recordedUntil ? Optional.of(new RecordingService.Position(dir, time - START, 10_000 - (time - START) % 10_000)) : Optional.empty();
        return new PhotoService(database, new UploadRules(database), recordings, dir.resolve("photos"), 10_000, Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC),
                (recording, offsetMs, photo) -> {
                    if (broken) throw new IOException("broken");
                    Files.writeString(photo, "photo " + offsetMs);
                }, (recording, offsetMs, durationMs, intervalMs, folder) -> {
                    for (int i = 0; i * intervalMs < durationMs; i++) Files.writeString(folder.resolve((i + 1) + ".jpg"), "sample " + (offsetMs + i * intervalMs));
                });
    }

    private List<Long> photoTimes() {
        return events.between("door", 0, Long.MAX_VALUE, 1).getFirst().photos().stream().map(p -> p.takenAt() - START).toList();
    }

    private void take(long now) throws InterruptedException {
        for (int i = 0; i < 10; i++) service(now).takePhotos();
    }

    @Test
    void takesAPhotoAtTheStartAndEach10Seconds() throws Exception {
        long id = events.start("door", START);
        take(START + 1_000);
        assertEquals(List.of(), photoTimes(), "the recording is not complete");

        recordedUntil = START + 60_000;
        take(START + 11_000);
        assertEquals(List.of(0L), photoTimes());

        events.extend(id, START + 25_000);
        take(START + 40_000);
        assertEquals(List.of(0L, 10_000L, 20_000L), photoTimes());

        long photo = events.between("door", 0, Long.MAX_VALUE, 1).getFirst().photos().get(1).id();
        assertEquals("photo 10000", Files.readString(service(START).file(service(START).find(photo, "door"::equals).orElseThrow())));
    }

    @Test
    void aPhotoIsNotAnalyzedOrShowsNothingOrShowsThings() throws Exception {
        recordedUntil = START + 60_000;
        events.extend(events.start("door", START), START + 25_000);
        take(START + 40_000);
        List<PhotoService.Photo> photos = service(START).notAnalyzed(10);
        assertEquals(List.of(20_000L, 10_000L, 0L), photos.stream().map(p -> p.takenAt() - START).toList());
        service(START).analyzed(photos.get(2).id(), Set.of(Thing.CAR, Thing.PERSON));
        service(START).analyzed(photos.get(1).id(), Set.of());
        assertEquals(Arrays.asList(List.of(Thing.PERSON, Thing.CAR), List.of(), null),
                events.between("door", 0, Long.MAX_VALUE, 1).getFirst().photos().stream().map(MotionEvents.Photo::things).toList());
        assertEquals(1, service(START).notAnalyzed(10).size());
    }

    /** The times of the pictures, and then the photos are analyzed as empty. */
    private List<Long> sample(long now, long interval) throws Exception {
        PhotoService photos = service(now);
        for (PhotoService.Photo p : photos.notAnalyzed(100)) photos.analyzed(p.id(), Set.of());
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            for (PhotoService.Samples s : photos.samples(interval, 3)) {
                for (PhotoService.Sample p : s.pictures()) {
                    assertEquals("sample " + (p.at() - START), Files.readString(p.file()));
                    times.add(p.at() - START);
                }
                photos.sampled(s);
                assertFalse(Files.exists(s.folder()));
            }
        }
        return times;
    }

    @Test
    void samplesTheTimeBetweenThePhotosOnce() throws Exception {
        long id = events.start("door", START);
        recordedUntil = START + 10_000;
        events.extend(id, START + 12_500);
        assertEquals(List.of(), sample(START + 11_000, 2_000), "the photo comes first");
        take(START + 11_000);
        assertTrue(service(START + 11_000).samples(2_000, 3).isEmpty(), "the photo is not analyzed");
        assertEquals(List.of(2_000L, 4_000L, 6_000L, 8_000L), sample(START + 11_000, 2_000));
        recordedUntil = START + 60_000;
        take(START + 21_000);
        assertEquals(List.of(12_000L), sample(START + 21_000, 2_000));
        events.extend(id, START + 16_500);
        assertEquals(List.of(14_000L, 16_000L), sample(START + 22_000, 2_000));
        service(START + 22_000).skipSamples();
        assertEquals(List.of(), sample(START + 22_000, 1_000));
    }

    @Test
    void aPictureBecomesAPhotoOnlyIfItShowsSomethingNew() throws Exception {
        recordedUntil = START + 60_000;
        events.extend(events.start("door", START), START + 9_000);
        take(START + 11_000);
        java.util.Map<String, Set<Thing>> shown = java.util.Map.of("sample 3000", Set.of(Thing.PERSON), "sample 4000", Set.of(Thing.PERSON),
                "sample 7000", Set.of(Thing.PERSON, Thing.PET));
        RecognitionTestAccess.analyze(service(START + 11_000), database, file -> shown.getOrDefault(Files.readString(file), Set.of()));
        assertEquals(List.of(0L, 3_000L, 7_000L), photoTimes());
        assertEquals(List.of(List.of(), List.of(Thing.PERSON), List.of(Thing.PERSON, Thing.PET)),
                events.between("door", 0, Long.MAX_VALUE, 1).getFirst().photos().stream().map(MotionEvents.Photo::things).toList());
    }

    @Test
    void takesEnoughPhotosIfOnlyPhotosAreUploaded() throws Exception {
        recordedUntil = START + 60_000;
        long id = events.start("door", START);
        take(START + 11_000);
        new UploadRules(database).set(new UploadRules.Rules(false, false, 2, false));
        events.extend(id, START + 12_000);
        take(START + 40_000);
        assertEquals(List.of(0L, 10_000L), photoTimes(), "a motion keeps its interval");
        events.extend(events.start("door", START + 30_000), START + 34_500);
        take(START + 50_000);
        assertEquals(List.of(30_000L, 32_000L, 34_000L), photoTimes());
        assertEquals(List.of(31_000L, 33_000L), sample(START + 50_000, 1_000).stream().filter(t -> t >= 30_000).toList());
    }

    private boolean unseen() {
        return database.query(rs -> rs.getBoolean(1), "SELECT unseen FROM motion_event").getFirst();
    }

    @Test
    void aFailedRecognitionIsNotTheSameAsNothing() throws Exception {
        recordedUntil = START + 60_000;
        events.extend(events.start("door", START), START + 3_000);
        take(START + 11_000);
        RecognitionTestAccess.analyze(service(START + 11_000), database, file -> Set.of());
        assertFalse(unseen());
        database.update("UPDATE motion_event SET next_sample_at = started_at + 1000");
        RecognitionTestAccess.analyze(service(START + 11_000), database, file -> {
            throw new IOException("broken");
        });
        assertTrue(unseen());
        database.update("UPDATE motion_event SET unseen = 0");
        database.update("UPDATE photo SET objects = NULL");
        RecognitionTestAccess.analyze(service(START + 11_000), database, file -> {
            throw new IOException("broken");
        });
        assertTrue(unseen());
        assertEquals(0, service(START).notAnalyzed(10).size(), "it is not tried again");
    }

    @Test
    void doesNotWaitForeverForAMissingRecording() throws Exception {
        events.extend(events.start("door", START), START + 5_000);
        take(START + 121_000);
        recordedUntil = START + 60_000;
        take(START + 122_000);
        assertEquals(List.of(), photoTimes());
    }

    @Test
    void goesOnAfterAnError() throws Exception {
        recordedUntil = START + 60_000;
        long id = events.start("door", START);
        broken = true;
        take(START + 11_000);
        broken = false;
        events.extend(id, START + 12_000);
        take(START + 30_000);
        assertEquals(List.of(10_000L), photoTimes());
    }

    @Test
    void deletesThePhotosWithTheEvent() throws Exception {
        recordedUntil = START + 60_000;
        events.start("door", START);
        events.start("hall", START);
        take(START + 11_000);
        events.deleteCamera("door");
        service(START).deleteOldPhotos();
        assertFalse(Files.exists(dir.resolve("photos/door/" + START + ".jpg")));
        assertTrue(Files.exists(dir.resolve("photos/hall/" + START + ".jpg")));
    }
}
