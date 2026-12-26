package camsquirrel.recording;

import camsquirrel.Database;
import camsquirrel.motion.MotionEvents;
import camsquirrel.recognition.RecognitionState;
import camsquirrel.recognition.RecognitionTestAccess;
import camsquirrel.store.RemoteStore;
import camsquirrel.store.VideoCipher;
import camsquirrel.store.VideoKeys;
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
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.*;

class RecordingServiceTest {
    private static final Instant START = Instant.parse("2026-12-23T10:00:00Z");
    private static final String KEY = "door/2026-12-23/" + START.getEpochSecond() + "-000000.mp4";

    @TempDir
    Path dir;
    private HikariDataSource dataSource;
    private SegmentRepository repository;
    private final FakeStore store = new FakeStore();
    private final TestClock clock = new TestClock();
    private RecordingService service;
    private VideoKeys keys;
    private RetentionSettings retention;
    private final RecognitionState recognition = new RecognitionState();
    private UploadRules rules;
    private final FakeFilter filter = new FakeFilter();
    private Path file;
    private final FakeSound sound = new FakeSound();

    @BeforeEach
    void setUp() throws IOException {
        keys = new VideoKeys(dir.toString());
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + dir.resolve("test.db") + "?foreign_keys=on&busy_timeout=5000");
        dataSource = new HikariDataSource(config);
        Flyway.configure().dataSource(dataSource).load().migrate();
        repository = new SegmentRepository(new Database(dataSource));
        service = service(store);
        file = dir.resolve("recordings").resolve(KEY);
        Files.createDirectories(file.getParent());
        Files.write(file, Fmp4InfoTest.sample());
    }

    @AfterEach
    void tearDown() {
        dataSource.close();
    }

    private RecordingService service(RemoteStore remote) {
        RecordingConfig config = new RecordingConfig(Duration.ofSeconds(10), Duration.ofHours(1), Duration.ofDays(1), Duration.ofDays(30));
        retention = new RetentionSettings(new Database(dataSource), config);
        rules = new UploadRules(new Database(dataSource));
        return new RecordingService(repository, config, retention, filter, rules, new MotionEvents(new Database(dataSource)), remote, keys, sound, dir.resolve("recordings"), clock);
    }

    /** The only object, decrypted. */
    private byte[] uploadedVideo() throws IOException {
        assertEquals(1, store.objects.size());
        String key = store.objects.keySet().iterator().next();
        return VideoCipher.decrypt(keys, RemoteName.inFolder(key), store.objects.get(key));
    }

    private Segment only() {
        return repository.between("door", 0, Long.MAX_VALUE).getFirst();
    }

    @Test
    void readsTheRemoteCopyAfterTheLocalOneExpired() throws IOException {
        service.register(file);
        service.upload();
        assertEquals("local", service.read(only(), 0, 100).source());

        clock.now = START.plus(Duration.ofDays(2));
        service.applyRetention();

        assertFalse(Files.exists(file));
        RecordingService.Content content = service.read(only(), 10, 100);
        assertEquals("remote", content.source());
        assertArrayEquals(Arrays.copyOfRange(Fmp4InfoTest.sample(), 10, 110), content.bytes());

        clock.now = START.plus(Duration.ofDays(31));
        service.applyRetention();
        assertTrue(store.objects.isEmpty());
    }

    @Test
    void keepsAnExpiredLocalFileUntilItIsUploaded() throws IOException {
        store.down = true;
        service.register(file);
        service.upload();
        clock.now = START.plus(Duration.ofDays(2));
        service.applyRetention();
        assertTrue(Files.exists(file));

        store.down = false;
        service.upload();
        service.applyRetention();
        assertFalse(Files.exists(file));
        assertTrue(only().remote());
    }

    @Test
    void aChangedRetentionAppliesToExistingRecordings() throws IOException {
        service.register(file);
        service.upload();
        assertEquals(new SegmentRepository.Usage(only().size(), only().size(), 0), repository.usage());
        retention.set(new RetentionSettings.Retention(Duration.ofHours(1), Duration.ofDays(5), Duration.ofDays(30)));
        clock.now = START.plus(Duration.ofDays(2));
        service.applyRetention();
        assertTrue(Files.exists(file));
        retention.set(new RetentionSettings.Retention(Duration.ofHours(1), Duration.ofDays(1), Duration.ofDays(30)));
        service.applyRetention();
        assertFalse(Files.exists(file));
    }

    @Test
    void keepsASegmentWithoutMotionForOneHourAndNeverUploadsIt() throws IOException {
        filter.onlyMotion = true;
        service.register(file);
        service.decide();
        clock.now = START.plus(Duration.ofMinutes(59));
        service.decide();
        service.upload();
        service.applyRetention();
        assertTrue(Files.exists(file));
        assertEquals(1, repository.between("door", 0, Long.MAX_VALUE).size());
        // It has no motion, whatever the camera records now.
        filter.onlyMotion = false;
        clock.now = START.plus(Duration.ofMinutes(62));
        service.decide();
        service.upload();
        service.applyRetention();
        assertFalse(Files.exists(file));
        assertFalse(repository.exists(KEY));
        assertTrue(store.objects.isEmpty());
    }

    @Test
    void keepsASegmentWithMotionAfterTheHour() throws IOException {
        filter.onlyMotion = true;
        filter.keep = true;
        service.register(file);
        clock.now = START.plus(Duration.ofHours(2));
        service.decide();
        service.upload();
        service.applyRetention();
        assertTrue(only().local() && only().remote());
    }

    @Test
    void uploadsASegmentWithMotionAfterTheDecision() throws IOException {
        filter.onlyMotion = true;
        filter.keep = true;
        service.register(file);
        service.upload();
        assertTrue(store.objects.isEmpty());
        clock.now = clock.now.plusSeconds(20);
        service.decide();
        service.upload();
        assertTrue(only().local() && only().remote());
    }

    @Test
    void keepsAnUndecidedSegmentIfTheCameraRecordsEverythingAgain() throws IOException {
        filter.onlyMotion = true;
        service.register(file);
        filter.onlyMotion = false;
        clock.now = clock.now.plusSeconds(20);
        service.decide();
        service.upload();
        assertTrue(only().local() && only().remote());
    }

    @Test
    void waitsBeforeItRetriesAnUpload() throws IOException {
        store.down = true;
        service.register(file);
        service.upload();
        store.down = false;
        service.upload();
        assertFalse(only().remote());
        clock.now = clock.now.plusSeconds(6);
        service.upload();
        assertTrue(only().remote());
    }

    @Test
    void fallsBackToTheRemoteCopyIfTheLocalFileWasDeletedByHand() throws IOException {
        service.register(file);
        service.upload();
        Files.delete(file);
        assertEquals("remote", service.read(only(), 0, 10).source());
    }

    @Test
    void expiresLocalFilesWithoutARemoteStore() throws IOException {
        store.on = store.configured = false;
        RecordingService localOnly = service(store);
        localOnly.register(file);
        clock.now = START.plus(Duration.ofDays(2));
        localOnly.applyRetention();
        assertFalse(Files.exists(file));
        assertFalse(repository.exists(KEY));
    }

    @Test
    void recoversAFileWithoutNotificationWhenItIsIdle() throws IOException {
        Files.setLastModifiedTime(file, FileTime.from(clock.now));
        service.reconcile();
        assertFalse(repository.exists(KEY));
        clock.now = clock.now.plusSeconds(60);
        service.reconcile();
        service.reconcile();
        assertEquals(4000, only().durationMs());
    }

    @Test
    void refusesAFileOutsideTheRecordings() {
        assertThrows(IllegalArgumentException.class, () -> service.register(dir.resolve("recordings/../test.db")));
    }

    @Test
    void playlistHasAnInitSectionForEachSegment() throws IOException {
        service.register(file);
        String uri = "/api/segments/" + only().id();
        String playlist = HlsPlaylist.of(repository.between("door", 0, Long.MAX_VALUE), false);
        assertTrue(playlist.contains("#EXT-X-MAP:URI=\"" + uri + "/init.mp4\"\n#EXTINF:4.000,\n" + uri + "/media.m4s\n"), playlist);
    }

    @Test
    void anOpenPlaylistHasNoEnd() throws IOException {
        service.register(file);
        var segments = repository.between("door", 0, Long.MAX_VALUE);
        assertEquals(1, segments.size());
        assertFalse(HlsPlaylist.of(segments, true).contains("#EXT-X-ENDLIST"));
        assertTrue(HlsPlaylist.of(segments, false).contains("#EXT-X-ENDLIST"));
    }

    @Test
    void removesTheSoundBeforeTheUpload() throws IOException {
        filter.sound = false;
        sound.down = true;
        assertThrows(IOException.class, () -> service.register(file));
        clock.now = clock.now.plus(Duration.ofDays(1000)); // The file is new, whatever its name says.
        service.reconcile();
        service.upload();
        assertTrue(store.objects.isEmpty());

        sound.down = false;
        service.reconcile();
        service.upload();
        assertFalse(only().hasSound());
        assertArrayEquals(Files.readAllBytes(file), uploadedVideo());
    }

    @Test
    void convertsTheSoundBeforeTheUpload() throws IOException {
        service.register(file);
        service.upload();
        assertEquals(List.of(file.toAbsolutePath()), sound.converted);
        assertTrue(only().hasSound());
    }

    @Test
    void keepsTheRecordingIfTheConversionFails() throws IOException {
        sound.down = true;
        service.register(file);
        service.upload();
        assertEquals(2, only().pcmTrack());
        assertArrayEquals(Fmp4InfoTest.sample(), uploadedVideo());
    }

    @Test
    void addsSilenceOnlyBetweenSegmentsWithSound() {
        Segment sound = new Segment(1, "door", "a", 0, 1000, 1, 2, 2, true, false, null, 0);
        Segment none = new Segment(2, "door", "b", 1000, 1000, 1, 2, Fmp4Info.NO_SOUND, true, false, null, 0);
        assertFalse(HlsPlaylist.of(List.of(none), false).contains("silence"));
        String mixed = HlsPlaylist.of(List.of(sound, none), false);
        String aac = HlsPlaylist.of(List.of(sound, none), false, true);
        assertTrue(aac.contains("init.mp4?aac=true") && aac.contains("media.m4s?silence=true&aac=true"), aac);
        assertFalse(HlsPlaylist.of(List.of(none), false, true).contains("aac"));
        assertTrue(mixed.contains("/1/init.mp4\"") && mixed.contains("/2/init.mp4?silence=true\"") && mixed.contains("/2/media.m4s?silence=true\n"), mixed);
    }

    @Test
    void findsThePositionOfATimeInTheLocalFile() throws IOException {
        long start = START.toEpochMilli();
        assertTrue(service.localPosition("door", start).isEmpty());
        service.register(file);
        long duration = only().durationMs();
        assertEquals(new RecordingService.Position(file.toAbsolutePath(), 100, duration - 100), service.localPosition("door", start + 100).orElseThrow());
        assertEquals(Math.max(0, duration - 300), service.localPosition("door", start + duration - 1).orElseThrow().offsetMs());
        assertTrue(service.localPosition("door", start + duration + 5).isEmpty());
        assertTrue(service.localPosition("hall", start).isEmpty());
    }

    @Test
    void countsOnlyTheUploadedRecordingsOfEachDay() throws IOException {
        Path nextDay = file.resolveSibling(START.getEpochSecond() + 86400 + "-000000.mp4");
        Files.copy(file, nextDay);
        service.register(file);
        service.register(nextDay);
        assertTrue(repository.dailyVolumes("REMOTE", 0, ZoneId.systemDefault()).isEmpty());
        assertEquals(2, repository.dailyVolumes("LOCAL", 0, ZoneId.systemDefault()).size());
        service.upload();
        String day = START.atZone(ZoneId.systemDefault()).toLocalDate().toString();
        assertEquals(new SegmentRepository.DailyVolume(day, "door", only().size(), 1), repository.dailyVolumes("REMOTE", 0, ZoneId.systemDefault()).getFirst());
        assertEquals(2, repository.dailyVolumes("REMOTE", 0, ZoneId.systemDefault()).size());
        assertEquals(1, repository.dailyVolumes("REMOTE", START.toEpochMilli() + 1, ZoneId.systemDefault()).size());
    }

    @Test
    void tellsWhereThereIsSomethingToPlay() {
        Database db = new Database(dataSource);
        long[][] segments = {{1000, 10_000}, {11_500, 10_000}, {40_000, 10_000}, {50_000, 10_000}, {90_000, 10_000}};
        for (int i = 0; i < segments.length; i++) {
            db.update("INSERT INTO segment (id, camera_id, rel_path, started_at, duration_ms, init_size, size, pcm_track) VALUES (?, 'door', ?, ?, ?, 1, 2, 0)",
                    i + 1, "p" + i, segments[i][0], segments[i][1]);
            db.update("INSERT INTO segment_copy (segment_id, store, state) VALUES (?, 'LOCAL', 'STORED')", i + 1);
        }
        var first = new SegmentRepository.Period(1000, 21_500);
        var second = new SegmentRepository.Period(40_000, 60_000);
        assertEquals(new SegmentRepository.Recorded(null, 90_000L, List.of(first, second)), repository.recorded("door", 0, 80_000));
        // A segment that began before the period, and one that ends after it.
        assertEquals(new SegmentRepository.Recorded(20_000L, 50_000L, List.of(new SegmentRepository.Period(11_500, 21_500), new SegmentRepository.Period(40_000, 50_000))),
                repository.recorded("door", 20_000, 45_000));
        assertEquals(new SegmentRepository.Recorded(21_500L, 40_000L, List.of()), repository.recorded("door", 25_000, 30_000));
        assertEquals(new SegmentRepository.Recorded(100_000L, null, List.of()), repository.recorded("door", 200_000, 300_000));
        assertEquals(new SegmentRepository.Recorded(null, null, List.of()), repository.recorded("hall", 0, 300_000));
        // Its last copy is not there yet, or no longer.
        db.update("UPDATE segment_copy SET state = 'PENDING' WHERE segment_id = 5");
        assertNull(repository.recorded("door", 0, 80_000).next());
    }

    @Test
    void theDaysAreThoseOfTheTimeZone() throws IOException {
        service.register(file);
        ZoneId west = ZoneId.of("America/Chicago"), east = ZoneId.of("Asia/Kathmandu");
        for (ZoneId zone : List.of(west, east)) {
            // The first and the last recording of a day, which is another day elsewhere.
            java.time.ZonedDateTime midnight = java.time.LocalDate.of(2026, 12, 24).atStartOfDay(zone);
            Database db = new Database(dataSource);
            db.update("UPDATE segment SET started_at = ?", midnight.toInstant().toEpochMilli());
            assertEquals("2026-12-24", repository.dailyVolumes("LOCAL", 0, zone).getFirst().day());
            db.update("UPDATE segment SET started_at = ?", midnight.toInstant().toEpochMilli() - 1);
            assertEquals("2026-12-23", repository.dailyVolumes("LOCAL", 0, zone).getFirst().day());
        }
        assertEquals("2026-12-23", repository.dailyVolumes("LOCAL", 0, east).getFirst().day());
        assertEquals("2026-12-23", repository.dailyVolumes("LOCAL", 0, west).getFirst().day());
    }

    @Test
    void anOlderRemoteCopyWithoutEncryptionStillPlays() throws IOException {
        service.register(file);
        service.upload();
        store.objects.clear();
        store.objects.put(KEY, Fmp4InfoTest.sample());
        new Database(dataSource).update("UPDATE segment_copy SET remote_key = NULL");
        Files.delete(file);
        assertArrayEquals(Arrays.copyOfRange(Fmp4InfoTest.sample(), 10, 110), service.read(only(), 10, 100).bytes());
        clock.now = START.plus(Duration.ofDays(31));
        service.applyRetention();
        assertTrue(store.objects.isEmpty());
    }

    @Test
    void uploadsTheRecordingAtOnceIfThereIsAMotion() throws IOException {
        filter.onlyMotion = true;
        filter.moving = true;
        service.register(file);
        service.upload();
        assertTrue(only().remote());
        assertTrue(RemoteName.parse(RemoteName.inFolder(only().remoteKey())).orElseThrow().motion());
    }

    @Test
    void uploadsTheRecordingBeforeAMotionWhenTheMotionStarts() throws IOException {
        filter.onlyMotion = true;
        service.register(file);
        service.decide();
        service.upload();
        assertTrue(store.objects.isEmpty());
        filter.moving = true; // The clock does not move.
        service.decide();
        service.upload();
        assertTrue(only().remote());
    }

    private PersonFilter people() {
        return new PersonFilter(new Database(dataSource), repository, filter, recognition, store, clock);
    }

    /** A motion during the recording, 60 s ago, completely analyzed. */
    private void motion(String objects) {
        long start = START.toEpochMilli() + 1000;
        Database db = new Database(dataSource);
        db.update("INSERT INTO motion_event (id, camera_id, started_at, ended_at, next_photo_at, next_sample_at) VALUES (1, 'door', ?1, ?1 + 1000, ?1 + 9000, ?1 + 9000)", start);
        if (objects != null) db.update("INSERT INTO photo (event_id, camera_id, taken_at, objects) VALUES (1, 'door', ?, ?)", start, objects);
        clock.now = START.plusSeconds(60);
    }

    /** Uploads after the decision about people. */
    private boolean uploadsWithPeopleOnly() {
        people().decide();
        service.decide();
        people().decide();
        service.upload();
        return only().remote();
    }

    @Test
    void uploadsOnlyAMotionWithAPerson() throws IOException {
        rules.set(new UploadRules.Rules(true, false, 5, true));
        service.register(file);
        service.upload();
        assertTrue(store.objects.isEmpty());
        motion("PET,CAR");
        assertFalse(uploadsWithPeopleOnly());
        assertTrue(only().local());
        new Database(dataSource).update("UPDATE photo SET objects = 'PERSON'");
        assertFalse(uploadsWithPeopleOnly(), "it is decided");
    }

    @Test
    void uploadsAsSoonAsAPersonIsFound() throws IOException {
        rules.set(new UploadRules.Rules(true, false, 5, true));
        filter.onlyMotion = filter.moving = true;
        service.register(file);
        motion("PERSON,CAR");
        clock.now = START.plusSeconds(4);
        assertTrue(uploadsWithPeopleOnly());
    }

    @Test
    void waitsForTheEndOfTheMotionAndForTheRecognition() throws IOException {
        Database db = new Database(dataSource);
        rules.set(new UploadRules.Rules(true, false, 5, true));
        service.register(file);
        motion("");
        clock.now = START.plusSeconds(16);
        assertFalse(uploadsWithPeopleOnly());
        clock.now = START.plusSeconds(60);
        db.update("UPDATE photo SET objects = NULL");
        assertFalse(uploadsWithPeopleOnly());
        assertEquals(1, repository.waitForPerson().size());
        clock.now = START.plus(Duration.ofDays(2));
        service.applyRetention();
        assertTrue(Files.exists(file), "the local file waits too");
        // The motion is deleted with the retention of the events only.
        assertTrue(uploadsWithPeopleOnly(), "the recognition never came");
    }

    @Test
    void uploadsIfTheRecognitionDoesNotWork() throws IOException {
        Database db = new Database(dataSource);
        rules.set(new UploadRules.Rules(true, false, 5, true));
        service.register(file);
        motion(null);
        assertEquals(PersonFilter.Result.UNKNOWN, people().of(1), "a motion without a photo");
        db.update("INSERT INTO photo (event_id, camera_id, taken_at, objects) VALUES (1, 'door', 1, '')");
        assertEquals(PersonFilter.Result.NOBODY, people().of(1));
        db.update("UPDATE motion_event SET unseen = 1");
        assertEquals(PersonFilter.Result.UNKNOWN, people().of(1), "an error");
        db.update("UPDATE motion_event SET unseen = 0");
        RecognitionTestAccess.turnOff(recognition);
        assertTrue(uploadsWithPeopleOnly(), "no model");
    }

    @Test
    void footageWithoutMotionStaysLocalUnlessTheDetectionWasBlind() throws IOException {
        rules.set(new UploadRules.Rules(true, false, 5, true));
        service.register(file);
        assertFalse(uploadsWithPeopleOnly());
        assertEquals(1, repository.waitForPerson().size(), "a motion can still start");
        clock.now = START.plusSeconds(60);
        filter.keep = true;
        assertTrue(uploadsWithPeopleOnly());

        Path next = file.resolveSibling(START.getEpochSecond() + 100 + "-000000.mp4");
        Files.copy(file, next);
        service.register(next);
        filter.keep = false;
        clock.now = START.plusSeconds(200);
        people().decide();
        service.upload();
        assertEquals(1, store.objects.size());
        assertTrue(repository.waitForPerson().isEmpty());
    }

    @Test
    void aNewRuleChangesOnlyNewRecordings() throws IOException {
        store.down = true;
        service.register(file);
        rules.set(new UploadRules.Rules(false, false, 5, false));
        Path next = file.resolveSibling(START.getEpochSecond() + 100 + "-000000.mp4");
        Files.copy(file, next);
        service.register(next);
        store.down = false;
        service.upload();
        assertEquals(1, store.objects.size());
        assertTrue(only().remote());
    }

    @Test
    void uploadsTheNewestRecordingFirst() throws IOException {
        Path newer = file.resolveSibling(START.getEpochSecond() + 10 + "-000000.mp4");
        Files.copy(file, newer);
        service.register(file);
        service.register(newer);
        store.duringPut = () -> store.down = true;
        service.upload();
        assertTrue(store.objects.keySet().iterator().next().contains("/" + (START.getEpochSecond() + 10) + "-"));
    }

    @Test
    void nothingDeletesALockedRecordingBeforeItsEnd() throws IOException {
        store.locks = true;
        service.register(file);
        service.upload();
        long end = START.toEpochMilli() + only().durationMs() + Duration.ofDays(30).toMillis();
        assertEquals(List.of(Instant.ofEpochMilli(end)), List.copyOf(store.locked.values()));
        retention.set(new RetentionSettings.Retention(Duration.ofHours(1), Duration.ofDays(1), Duration.ofDays(1)));
        clock.now = START.plus(Duration.ofDays(3));
        service.applyRetention();
        assertFalse(only().local());
        assertTrue(only().remote());

        removeCamera();
        clock.now = clock.now.plusSeconds(120);
        service.purgeRemovedCameras();
        assertTrue(repository.exists(KEY));
        assertEquals(1, repository.removedCameras(Long.MAX_VALUE).size());
        clock.now = Instant.ofEpochMilli(end + 1);
        service.purgeRemovedCameras();
        assertTrue(store.objects.isEmpty());
        assertTrue(repository.removedCameras(Long.MAX_VALUE).isEmpty());
    }

    @Test
    void waitsADayIfTheStoreRefusesToDeleteARestoredRecording() throws IOException {
        store.locks = true;
        service.register(file);
        service.upload();
        new Database(dataSource).update("UPDATE segment_copy SET locked_until = 1 WHERE store = 'REMOTE'"); // As after a restore.
        Instant end = store.locked.values().iterator().next();
        store.locked.replaceAll((k, v) -> end.plus(Duration.ofHours(30)));
        clock.now = end.plusSeconds(1);
        service.applyRetention();
        assertTrue(only().remote());
        clock.now = end.plus(Duration.ofHours(23));
        store.locked.clear();
        service.applyRetention();
        assertEquals(1, store.objects.size());
        clock.now = end.plus(Duration.ofHours(25));
        service.applyRetention();
        assertTrue(store.objects.isEmpty());
    }

    private void removeCamera() {
        new Database(dataSource).update("INSERT INTO removed_camera (id, removed_at) VALUES ('door', ?)", clock.millis());
    }

    @Test
    void deletesAllCopiesOfARemovedCamera() throws IOException {
        Path other = dir.resolve("recordings").resolve(KEY.replace("door/", "hall/"));
        Files.createDirectories(other.getParent());
        Files.copy(file, other);
        service.register(other);
        service.register(file);
        service.upload();
        removeCamera();
        store.down = true;
        service.purgeRemovedCameras();
        assertTrue(repository.exists(KEY), "S3 is down: try again later");

        store.down = false;
        service.purgeRemovedCameras();
        assertFalse(repository.exists(KEY));
        assertFalse(Files.exists(file));
        assertEquals(1, store.objects.size());
        assertEquals(1, repository.removedCameras(Long.MAX_VALUE).size(), "a last file can still come");

        Files.write(file, new byte[10]); // incomplete, and never registered
        clock.now = clock.now.plusSeconds(61);
        service.purgeRemovedCameras();
        assertFalse(Files.exists(dir.resolve("recordings/door")));
        assertTrue(repository.removedCameras(Long.MAX_VALUE).isEmpty());
        assertTrue(Files.exists(other) && repository.exists(KEY.replace("door/", "hall/")));
    }

    @Test
    void anUploadThatEndsAfterTheRemovalLeavesNoRemoteCopy() throws IOException {
        service.register(file);
        store.duringPut = () -> new Database(dataSource).update("DELETE FROM segment_copy WHERE store = 'REMOTE'");
        service.upload();
        assertTrue(store.objects.isEmpty());
    }

    private static final class FakeSound implements SoundEditor {
        boolean down;
        final List<Path> converted = new java.util.ArrayList<>();

        /** The sample file with its sound track hidden. */
        @Override
        public void removeSound(Path file) throws IOException {
            if (down) throw new IOException("no FFmpeg");
            byte[] bytes = Files.readAllBytes(file);
            Fmp4Info.hideTrack(bytes, 2);
            Files.write(file, bytes);
        }

        @Override
        public void toFlac(Path file) throws IOException {
            if (down) throw new IOException("no FFmpeg");
            converted.add(file);
        }
    }

    private static final class FakeFilter implements RecordingFilter {
        private boolean sound = true;

        @Override
        public boolean recordsSound(String cameraId) {
            return sound;
        }

        boolean onlyMotion;
        boolean keep;
        boolean moving;

        @Override
        public boolean hasMotion(String cameraId, long from, long to) {
            return moving;
        }

        @Override
        public boolean onlyMotion(String cameraId) {
            return onlyMotion;
        }

        @Override
        public boolean keep(Segment segment) {
            return keep;
        }

        @Override
        public long marginMs() {
            return 10_000;
        }
    }

    private final class FakeStore implements RemoteStore {
        final Map<String, byte[]> objects = new HashMap<>();
        boolean down;
        boolean on = true;
        boolean configured = true;
        boolean locks;
        final Map<String, Instant> locked = new HashMap<>();
        private final Lock lock = new ReentrantLock();
        Runnable duringPut = () -> {
        };

        @Override
        public boolean uploads() {
            return on;
        }

        @Override
        public boolean configured() {
            return configured;
        }

        @Override
        public Lock lock() {
            return lock;
        }

        @Override
        public boolean locks() {
            return locks;
        }

        @Override
        public void put(String key, byte[] content, Instant lockUntil) throws IOException {
            if (down) throw new IOException("down");
            objects.put(key, content);
            if (lockUntil != null) locked.put(key, lockUntil);
            duringPut.run();
        }

        @Override
        public byte[] read(String key) throws IOException {
            if (!objects.containsKey(key)) throw new IOException("no object " + key);
            return objects.get(key);
        }

        @Override
        public byte[] read(String key, long offset, int length) throws IOException {
            return Arrays.copyOfRange(read(key), (int) offset, (int) offset + length);
        }

        @Override
        public void delete(String key) throws IOException {
            if (down) throw new IOException("down");
            if (locked.getOrDefault(key, Instant.MIN).isAfter(clock.now)) throw new IOException("locked");
            objects.remove(key);
        }

        @Override
        public void list(String prefix, java.util.function.Consumer<List<Item>> portion) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class TestClock extends Clock {
        Instant now = START.plusSeconds(10);

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
