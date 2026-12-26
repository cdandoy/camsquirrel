package camsquirrel.motion;

import camsquirrel.Database;
import camsquirrel.recognition.Thing;
import camsquirrel.recording.RecordingService;
import io.micronaut.context.annotation.Value;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Takes photos of each motion: one at its start, then one at each interval. They come from the recordings. */
@Singleton
public class PhotoService {
    private static final Logger LOG = LoggerFactory.getLogger(PhotoService.class);
    private static final int BATCH = 50;
    /** The recording of an older time does not come any more. */
    private static final long WAIT_MS = 120_000;
    private static final long FFMPEG_TIMEOUT_S = 20;
    private static final String SCALE = "scale='min(1280,iw)':-2";

    /** Writes the picture at a position of a recording to a JPEG file. */
    @FunctionalInterface
    interface Extractor {
        void extract(Path recording, long offsetMs, Path photo) throws IOException, InterruptedException;
    }

    /** Writes the pictures of a recording at each interval to 1.jpg, 2.jpg ... in the folder. */
    @FunctionalInterface
    interface Sampler {
        void extract(Path recording, long offsetMs, long durationMs, long intervalMs, Path folder) throws IOException, InterruptedException;
    }

    /** Finds the local recording of a time. */
    @FunctionalInterface
    interface Recordings {
        Optional<RecordingService.Position> localPosition(String cameraId, long time);
    }

    private record Due(long eventId, String cameraId, long at) {
    }

    public record Photo(long id, String cameraId, long takenAt) {
    }

    private final Database database;
    private final Recordings recordings;
    private final Path root;
    private final long intervalMs;
    private final Clock clock;
    private final Extractor extractor;
    private final Sampler sampler;

    @Inject
    PhotoService(Database database, RecordingService recordings, MotionConfig config, @Value("${camsquirrel.data-dir}") String dataDir) {
        this(database, recordings::localPosition, Path.of(dataDir).toAbsolutePath().normalize().resolve("photos"), config.photoInterval().toMillis(),
                Clock.systemUTC(), (recording, offsetMs, photo) -> ffmpeg(config.ffmpeg(), recording, offsetMs, photo),
                (recording, offsetMs, durationMs, intervalMs, folder) -> samples(config.ffmpeg(), recording, offsetMs, durationMs, intervalMs, folder));
    }

    PhotoService(Database database, Recordings recordings, Path root, long intervalMs, Clock clock, Extractor extractor, Sampler sampler) {
        this.database = database;
        this.recordings = recordings;
        this.root = root;
        this.intervalMs = intervalMs;
        this.clock = clock;
        this.extractor = extractor;
        this.sampler = sampler;
    }

    @Scheduled(fixedDelay = "2s", initialDelay = "10s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void takePhotos() throws InterruptedException {
        List<Due> due = database.query(rs -> new Due(rs.getLong(1), rs.getString(2), rs.getLong(3)), """
                SELECT id, camera_id, next_photo_at FROM motion_event WHERE next_photo_at <= ended_at
                ORDER BY next_photo_at DESC LIMIT ?
                """, BATCH);
        for (Due d : due) {
            Optional<RecordingService.Position> position = recordings.localPosition(d.cameraId(), d.at());
            if (position.isPresent()) {
                try {
                    take(d, position.get());
                } catch (IOException e) {
                    LOG.warn("No photo of {} at {}: {}", d.cameraId(), d.at(), e.getMessage());
                }
            } else if (clock.millis() - d.at() < WAIT_MS) {
                continue; // The recording is not complete yet.
            }
            database.update("UPDATE motion_event SET next_photo_at = ? WHERE id = ?", d.at() + intervalMs, d.eventId());
        }
    }

    private void take(Due d, RecordingService.Position position) throws IOException, InterruptedException {
        Path file = file(d.cameraId(), d.at());
        Files.createDirectories(file.getParent());
        Path unfinished = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            extractor.extract(position.file(), position.offsetMs(), unfinished);
            Files.move(unfinished, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(unfinished);
        }
        database.update("INSERT INTO photo (event_id, camera_id, taken_at) VALUES (?, ?, ?)", d.eventId(), d.cameraId(), d.at());
    }

    /** Deletes the photos of the events that are gone: their time is over, or their camera was removed. */
    @Scheduled(fixedDelay = "15s", initialDelay = "20s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void deleteOldPhotos() {
        List<Photo> old = database.query(PhotoService::photo, """
                SELECT * FROM photo WHERE NOT EXISTS (SELECT 1 FROM motion_event e WHERE e.id = event_id) LIMIT 1000
                """);
        for (Photo p : old) {
            try {
                Files.deleteIfExists(file(p.cameraId(), p.takenAt()));
                database.update("DELETE FROM photo WHERE id = ?", p.id());
            } catch (IOException e) {
                LOG.warn("Cannot delete a photo of {}: {}", p.cameraId(), e.getMessage());
            }
        }
    }

    Optional<Path> find(long id, Predicate<String> camera) {
        return database.query(PhotoService::photo, "SELECT * FROM photo WHERE id = ?", id).stream().filter(p -> camera.test(p.cameraId()))
                .map(p -> file(p.cameraId(), p.takenAt())).filter(Files::exists).findFirst();
    }

    private static Photo photo(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Photo(rs.getLong("id"), rs.getString("camera_id"), rs.getLong("taken_at"));
    }

    public record Sample(Path file, long at) {
    }

    /** Pictures of one motion from one recording. {@code known}: what the photos of the motion already show. Call {@link #sampled} at the end. */
    public record Samples(long eventId, String cameraId, Set<Thing> known, List<Sample> pictures, Path folder, long next) {
    }

    /**
     * The next pictures between the photos, of the newest motions first. The photos before them are analyzed already, so
     * that the same person does not get a photo again.
     */
    public List<Samples> samples(long interval, int limit) throws InterruptedException {
        record Event(long id, String cameraId, long startedAt, long endedAt, long next, String known) {
        }
        List<Event> due = database.query(rs -> new Event(rs.getLong("id"), rs.getString("camera_id"), rs.getLong("started_at"),
                rs.getLong("ended_at"), rs.getLong("next_sample_at"), rs.getString("known")), """
                SELECT e.*, (SELECT ifnull(group_concat(nullif(objects, '')), '') FROM photo WHERE event_id = e.id) AS known
                FROM motion_event e WHERE next_sample_at <= ended_at AND next_photo_at > next_sample_at
                  AND NOT EXISTS (SELECT 1 FROM photo WHERE event_id = e.id AND objects IS NULL)
                ORDER BY next_sample_at DESC LIMIT ?
                """, BATCH);
        List<Samples> result = new ArrayList<>();
        for (Event e : due) {
            if (result.size() == limit) break;
            RecordingService.Position position = recordings.localPosition(e.cameraId(), e.next()).orElse(null);
            if (position == null) {
                // The recording comes soon, or never. Then the next one starts a little later.
                if (clock.millis() - e.next() >= WAIT_MS) setNextSample(e.id(), e.next() + interval);
                continue;
            }
            long duration = Math.min(position.remainingMs(), e.endedAt() - e.next() + 1);
            long count = (duration + interval - 1) / interval;
            List<Sample> pictures = new ArrayList<>();
            Path folder = null;
            try {
                folder = Files.createTempDirectory("camsquirrel");
                sampler.extract(position.file(), position.offsetMs(), duration, interval, folder);
                for (int i = 0; i < count; i++) {
                    long at = e.next() + i * interval;
                    Path file = folder.resolve((i + 1) + ".jpg");
                    // At the other times there is a photo.
                    if ((at - e.startedAt()) % intervalMs != 0 && Files.exists(file)) pictures.add(new Sample(file, at));
                }
            } catch (IOException x) {
                LOG.warn("No pictures of {} at {}: {}", e.cameraId(), e.next(), x.getMessage());
            }
            Set<Thing> known = e.known().isEmpty() ? Set.of() : Arrays.stream(e.known().split(",")).map(Thing::valueOf).collect(Collectors.toSet());
            result.add(new Samples(e.id(), e.cameraId(), known, pictures, folder, e.next() + count * interval));
        }
        return result;
    }

    /** Makes a photo of the picture. */
    public void keep(Samples samples, Sample sample, Set<Thing> things) throws IOException {
        Path file = file(samples.cameraId(), sample.at());
        Files.createDirectories(file.getParent());
        Files.move(sample.file(), file, StandardCopyOption.REPLACE_EXISTING);
        database.update("INSERT INTO photo (event_id, camera_id, taken_at, objects) VALUES (?, ?, ?, ?)", samples.eventId(), samples.cameraId(), sample.at(), names(things));
    }

    /** The pictures are not needed any more. */
    public void sampled(Samples samples) {
        setNextSample(samples.eventId(), samples.next());
        if (samples.folder() == null) return;
        try (Stream<Path> files = Files.list(samples.folder())) {
            for (Path file : files.toList()) Files.delete(file);
            Files.delete(samples.folder());
        } catch (IOException e) {
            LOG.warn("Cannot delete {}: {}", samples.folder(), e.getMessage());
        }
    }

    /** Someone turned the pictures between the photos off: the present motions are not looked at later. */
    public void skipSamples() {
        database.update("UPDATE motion_event SET next_sample_at = ended_at + 1 WHERE next_sample_at <= ended_at");
    }

    private void setNextSample(long eventId, long at) {
        database.update("UPDATE motion_event SET next_sample_at = ? WHERE id = ?", at, eventId);
    }

    private static String names(Set<Thing> things) {
        return things.stream().sorted().map(Thing::name).collect(Collectors.joining(","));
    }

    /** The newest photos that nobody has analyzed. */
    public List<Photo> notAnalyzed(int limit) {
        return database.query(PhotoService::photo, "SELECT * FROM photo WHERE objects IS NULL ORDER BY taken_at DESC LIMIT ?", limit);
    }

    public void analyzed(long id, Set<Thing> things) {
        database.update("UPDATE photo SET objects = ? WHERE id = ?", names(things), id);
    }

    public Path file(Photo photo) {
        return file(photo.cameraId(), photo.takenAt());
    }

    private Path file(String cameraId, long takenAt) {
        return root.resolve(cameraId).resolve(takenAt + ".jpg");
    }

    private static void ffmpeg(String ffmpeg, Path recording, long offsetMs, Path photo) throws IOException, InterruptedException {
        run(ffmpeg, "-ss", offsetMs + "ms", "-i", recording.toString(), "-frames:v", "1", "-vf", SCALE, "-q:v", "4",
                "-f", "image2", "-c:v", "mjpeg", "-y", photo.toString());
        if (!Files.exists(photo)) throw new IOException("FFmpeg wrote no picture");
    }

    private static void samples(String ffmpeg, Path recording, long offsetMs, long durationMs, long intervalMs, Path folder) throws IOException, InterruptedException {
        run(ffmpeg, "-ss", offsetMs + "ms", "-i", recording.toString(), "-t", durationMs + "ms",
                "-vf", "fps=1000/" + intervalMs + ":start_time=0:round=up," + SCALE, "-q:v", "4", "-f", "image2", "-c:v", "mjpeg", folder.resolve("%d.jpg").toString());
    }

    private static void run(String ffmpeg, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(ffmpeg, "-nostdin", "-loglevel", "error", "-threads", "1"));
        command.addAll(List.of(args));
        Process p = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!p.waitFor(FFMPEG_TIMEOUT_S, TimeUnit.SECONDS)) throw new IOException("FFmpeg does not end");
        } finally {
            p.destroyForcibly();
        }
        if (p.exitValue() != 0) throw new IOException("FFmpeg failed with code " + p.exitValue());
    }
}
