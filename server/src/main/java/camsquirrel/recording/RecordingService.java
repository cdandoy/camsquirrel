package camsquirrel.recording;

import camsquirrel.motion.MotionEvents;
import camsquirrel.store.RemoteStore;
import camsquirrel.store.VideoCipher;
import camsquirrel.store.VideoKeys;
import io.micronaut.context.annotation.Value;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The life of a segment: registered when complete, uploaded, read from the nearest copy, and deleted per store. */
@Singleton
public class RecordingService {
    private static final Logger LOG = LoggerFactory.getLogger(RecordingService.class);
    private static final int BATCH = 200;
    private static final int CACHE = 8;
    private static final long DAY_MS = Duration.ofDays(1).toMillis();
    private static final long DETECTION_DELAY_MS = 5_000;
    /** MediaMTX and the motion detection of a removed camera have certainly stopped after this time. */
    private static final long REMOVAL_MS = 60_000;
    /** camera/2026-12-23/1766534400-123456.mp4: epoch seconds, then microseconds. */
    private static final Pattern REL_PATH = Pattern.compile("([a-z0-9-]+)/\\d{4}-\\d{2}-\\d{2}/(\\d+)-(\\d{6})\\.mp4");

    private final SegmentRepository repository;
    private final RecordingConfig config;
    private final RetentionSettings retention;
    private final RecordingFilter filter;
    private final UploadRules rules;
    private final MotionEvents events;
    private final SoundEditor soundEditor;
    private final RemoteStore remote;
    private final VideoKeys keys;
    private final Path root;
    private final Clock clock;
    private final Map<String, byte[]> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > CACHE;
        }
    };
    private final Set<String> unreadable = ConcurrentHashMap.newKeySet();

    @jakarta.inject.Inject
    RecordingService(SegmentRepository repository, RecordingConfig config, RetentionSettings retention,
                     RecordingFilter filter, UploadRules rules, MotionEvents events, RemoteStore remote, VideoKeys keys,
                     SoundEditor soundEditor, @Value("${camsquirrel.data-dir}") String dataDir) {
        this(repository, config, retention, filter, rules, events, remote, keys, soundEditor, Path.of(dataDir).toAbsolutePath().normalize().resolve("recordings"), Clock.systemUTC());
    }

    RecordingService(SegmentRepository repository, RecordingConfig config, RetentionSettings retention,
                     RecordingFilter filter, UploadRules rules, MotionEvents events, RemoteStore remote, VideoKeys keys,
                     SoundEditor soundEditor, Path root, Clock clock) {
        this.soundEditor = soundEditor;
        this.repository = repository;
        this.config = config;
        this.retention = retention;
        this.filter = filter;
        this.rules = rules;
        this.events = events;
        this.remote = remote;
        this.keys = keys;
        this.root = root;
        this.clock = clock;
    }

    private static final class SoundNotRemovedException extends IOException {
        SoundNotRemovedException(Path file, IOException cause) {
            super("Cannot remove the sound of " + file + ": " + cause.getMessage(), cause);
        }
    }

    /** Registers a file that MediaMTX has finished. Refuses a path outside the recordings folder. */
    public void register(Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        String relPath = path.startsWith(root) ? root.relativize(path).toString().replace('\\', '/') : "";
        Matcher m = REL_PATH.matcher(relPath);
        if (!m.matches()) throw new IllegalArgumentException("Not a recording: " + file);
        long startedAt = Long.parseLong(m.group(2)) * 1000 + Long.parseLong(m.group(3)) / 1000;
        Fmp4Info info = Fmp4Info.read(path);
        if (info.pcmTrack() != Fmp4Info.NO_SOUND && !filter.recordsSound(m.group(1))) {
            // Before anything else can read or upload the file.
            try {
                soundEditor.removeSound(path);
            } catch (IOException e) {
                throw new SoundNotRemovedException(file, e);
            }
            info = Fmp4Info.read(path);
        } else if (info.pcmTrack() > 0) {
            try {
                soundEditor.toFlac(path);
                info = Fmp4Info.read(path);
            } catch (IOException e) {
                LOG.warn("{} keeps its PCM sound: {}", relPath, e.getMessage());
            }
        }
        boolean undecided = filter.onlyMotion(m.group(1)) && !nearMotion(m.group(1), startedAt, info.durationMs());
        UploadRules.Rules r = rules.get();
        SegmentRepository.Upload upload = !r.video() ? SegmentRepository.Upload.NO : r.onlyPeople() ? SegmentRepository.Upload.IF_PERSON : SegmentRepository.Upload.YES;
        repository.insert(m.group(1), relPath, startedAt, info, remote.uploads() && !undecided, undecided, upload);
    }

    /** It is certain already that the recording is kept: thieves do not wait until the motion is over. */
    private boolean nearMotion(String cameraId, long startedAt, long durationMs) {
        return filter.hasMotion(cameraId, startedAt - filter.marginMs(), startedAt + durationMs + filter.marginMs());
    }

    /** For the cameras that keep only motion: the segments with motion go to the upload. The others stay for a short time. */
    @Scheduled(fixedDelay = "1s", initialDelay = "10s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void decide() {
        // To be sure that there is no motion, that of the margin after the segment must be known.
        long cutoff = clock.millis() - filter.marginMs() - DETECTION_DELAY_MS;
        for (Segment s : repository.undecided(clock.millis(), BATCH)) {
            boolean complete = s.startedAt() + s.durationMs() < cutoff;
            // The camera can record everything again since then.
            if (!filter.onlyMotion(s.cameraId()) || nearMotion(s.cameraId(), s.startedAt(), s.durationMs()) || complete && filter.keep(s)) {
                repository.keep(s.id(), remote.uploads());
            } else if (complete) {
                repository.quiet(s.id());
            }
        }
    }

    /** Finds the files whose notification was lost, for example after a crash or a power loss. */
    @Scheduled(fixedDelay = "30s", initialDelay = "2s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void reconcile() throws IOException {
        if (!Files.isDirectory(root)) return;
        Instant idle = clock.instant().minus(config.segmentDuration()).minus(Duration.ofSeconds(30));
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(p -> p.toString().endsWith(".mp4")).toList();
        }
        for (Path file : files) {
            String relPath = root.relativize(file).toString().replace('\\', '/');
            if (unreadable.contains(relPath)) continue;
            try {
                if (Files.getLastModifiedTime(file).toInstant().isAfter(idle) || repository.exists(relPath)) continue;
                register(file);
                LOG.info("Recovered {}", relPath);
            } catch (SoundNotRemovedException e) {
                LOG.warn("{}, will retry", e.getMessage());
            } catch (NoSuchFileException e) {
                // Retention deleted it in the meantime.
            } catch (IOException | IllegalArgumentException e) {
                unreadable.add(relPath);
                LOG.warn("Ignored {}: {}", relPath, e.getMessage());
            }
        }
    }

    /** One after the other, and always the newest one: a new recording does not wait for a long queue. */
    @Scheduled(fixedDelay = "1s", initialDelay = "2s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void upload() {
        while (remote.uploads()) {
            List<Segment> due = repository.uploadsDue(clock.millis(), 1);
            if (due.isEmpty()) return;
            Segment s = due.getFirst();
            Path file = root.resolve(s.relPath());
            if (!Files.exists(file)) {
                LOG.error("Cannot upload {}: the local file is gone", s.relPath());
                repository.removeCopy(s.id(), "REMOTE");
                repository.removeCopy(s.id(), "LOCAL");
                continue;
            }
            remote.lock().lock();
            try {
                if (!remote.uploads()) return;
                VideoKeys.Key key = keys.forEncryption();
                String name = RemoteName.of(s, filter.hasMotion(s.cameraId(), s.startedAt(), s.startedAt() + s.durationMs())).text();
                String object = RemoteName.folder(key) + name;
                long expires = s.startedAt() + s.durationMs() + retention.get().remote().toMillis();
                boolean locked = remote.locks() && expires > clock.millis() + DETECTION_DELAY_MS;
                remote.put(object, VideoCipher.encrypt(key, name, Files.readAllBytes(file)), locked ? Instant.ofEpochMilli(expires) : null);
                if (!repository.uploaded(s.id(), object, locked ? expires : 0)) remote.delete(object);
            } catch (IOException e) {
                LOG.warn("Upload of {} failed, will retry: {}", s.relPath(), e.getMessage());
                repository.uploadFailed(s.id(), clock.millis());
                return; // The store is probably down: do not try the whole queue.
            } finally {
                remote.lock().unlock();
            }
        }
    }

    private void deleteRemote(Segment s) throws IOException {
        remote.delete(s.remoteKey() == null ? s.relPath() : s.remoteKey());
    }

    @Scheduled(fixedDelay = "15s", initialDelay = "5s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void applyRetention() {
        long now = clock.millis();
        long local = retention.get().local().toMillis();
        events.deleteBefore(now - (!remote.configured() ? local : Math.max(local, retention.get().remote().toMillis())));
        if (remote.configured()) {
            for (Segment s : repository.expiredRemote(now - retention.get().remote().toMillis(), now, BATCH)) {
                remote.lock().lock();
                try {
                    if (s.remote()) deleteRemote(s);
                    repository.removeCopy(s.id(), "REMOTE");
                } catch (IOException e) {
                    LOG.warn("Cannot delete the remote copy of {}: {}", s.relPath(), e.getMessage());
                    if (s.lockedUntil() == 0) break;
                    // Probably still locked: after a restore, nobody knows until when.
                    repository.postpone(s.id(), now + DAY_MS);
                } finally {
                    remote.lock().unlock();
                }
            }
        }
        deleteLocal(repository.expiredQuiet(now - retention.get().full().toMillis(), BATCH));
        deleteLocal(repository.expiredLocal(now - local, BATCH));
    }

    /** Deletes all copies of the recordings of the removed cameras. After an error, it goes on the next time. */
    @Scheduled(fixedDelay = "5s", initialDelay = "10s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void purgeRemovedCameras() {
        List<String> stopped = repository.removedCameras(clock.millis() - REMOVAL_MS);
        for (String camera : repository.removedCameras(Long.MAX_VALUE)) {
            try {
                List<Segment> segments;
                while (!(segments = repository.deletable(camera, clock.millis(), BATCH)).isEmpty()) {
                    for (Segment s : segments) {
                        if (s.lockedUntil() <= clock.millis()) {
                            remote.lock().lock();
                            try {
                                if (s.remote() && remote.configured()) deleteRemote(s);
                                repository.removeCopy(s.id(), "REMOTE");
                            } catch (IOException e) {
                                if (s.lockedUntil() == 0) throw e;
                                repository.postpone(s.id(), clock.millis() + DAY_MS);
                            } finally {
                                remote.lock().unlock();
                            }
                        }
                        Files.deleteIfExists(root.resolve(s.relPath()));
                        repository.removeCopy(s.id(), "LOCAL");
                    }
                }
                events.deleteCamera(camera);
                if (!stopped.contains(camera)) continue;
                // The rest: files that are not registered, and empty folders.
                deleteFolder(root.resolve(camera));
                // The rest is locked. Its rows stay until the store can delete it.
                if (repository.hasRecordings(camera)) continue;
                repository.forgetCamera(camera);
                LOG.info("Deleted all recordings of the removed camera {}", camera);
            } catch (IOException e) {
                LOG.warn("Cannot delete the recordings of the removed camera {}, will retry: {}", camera, e.getMessage());
            }
        }
    }

    private static void deleteFolder(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return;
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(folder)) {
            paths = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : paths) Files.deleteIfExists(path);
    }

    private void deleteLocal(List<Segment> segments) {
        for (Segment s : segments) {
            try {
                Files.deleteIfExists(root.resolve(s.relPath()));
                repository.removeCopy(s.id(), "LOCAL");
            } catch (IOException e) {
                LOG.warn("Cannot delete {}: {}", s.relPath(), e.getMessage());
            }
        }
    }

    /** {@code remainingMs}: from the offset to the end of the file. */
    public record Position(Path file, long offsetMs, long remainingMs) {
    }

    /** The local recording of a time. Empty if there is none, or not yet. */
    public Optional<Position> localPosition(String cameraId, long time) {
        // FFmpeg finds no picture at the very end of a file.
        return repository.between(cameraId, time, time + 1).stream().filter(Segment::local).findFirst()
                .map(s -> {
                    long offset = Math.clamp(time - s.startedAt(), 0, Math.max(0, s.durationMs() - 300));
                    return new Position(root.resolve(s.relPath()), offset, s.durationMs() - offset);
                })
                .filter(p -> Files.exists(p.file()));
    }

    /** The player asks for the start and for the rest of a recording: one download is enough. */
    private byte[] decrypted(Segment s) throws IOException {
        synchronized (cache) {
            byte[] known = cache.get(s.remoteKey());
            if (known != null) return known;
        }
        byte[] bytes = VideoCipher.decrypt(keys, RemoteName.inFolder(s.remoteKey()), remote.read(s.remoteKey()));
        synchronized (cache) {
            cache.put(s.remoteKey(), bytes);
        }
        return bytes;
    }

    public record Content(byte[] bytes, String source) {
    }

    /** Reads from the local disk, or from the remote store if the local copy expired or was deleted by hand. */
    public Content read(Segment s, long offset, int length) throws IOException {
        if (s.local()) {
            try (RandomAccessFile f = new RandomAccessFile(root.resolve(s.relPath()).toFile(), "r")) {
                byte[] bytes = new byte[length];
                f.seek(offset);
                f.readFully(bytes);
                return new Content(bytes, "local");
            } catch (IOException e) {
                if (!s.remote()) throw e;
            }
        }
        if (!remote.configured()) throw new IOException("No copy of " + s.relPath());
        if (s.remoteKey() == null) return new Content(remote.read(s.relPath(), offset, length), "remote");
        byte[] all = decrypted(s);
        if (offset + length > all.length) throw new IOException(s.relPath() + " is not complete");
        return new Content(Arrays.copyOfRange(all, (int) offset, (int) offset + length), "remote");
    }
}
