package camsquirrel.recording;

import camsquirrel.InputException;
import camsquirrel.camera.Camera;
import camsquirrel.camera.CameraRepository;
import camsquirrel.motion.MotionEvents;
import camsquirrel.motion.Sensitivity;
import camsquirrel.store.RemoteStorage;
import camsquirrel.store.SegmentStore;
import camsquirrel.store.VideoCipher;
import camsquirrel.store.VideoKeys;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;

/** Rebuilds the list of the recordings from the remote store alone, for example after someone stole the first computer. */
@Singleton
public class RestoreService {
    private static final Logger LOG = LoggerFactory.getLogger(RestoreService.class);
    /** Two recordings with a shorter pause belong to the same motion. */
    private static final long GAP_MS = 3_000;
    private static final long DAY_MS = Duration.ofDays(1).toMillis();

    /** {@code error}: the last restore stopped. {@code recordings}, {@code photos} and {@code cameras}: what is new here. */
    @Serdeable
    public record State(boolean running, boolean done, int found, int recordings, int photos, int cameras, @Nullable String error) {
    }

    private record Period(long from, long to) {
    }

    private final RemoteStorage remote;
    private final VideoKeys keys;
    private final CameraBackup backups;
    private final CameraRepository cameras;
    private final SegmentRepository segments;
    private final MotionEvents events;
    private final PhotoUploads photoUploads;
    private final RetentionSettings retention;
    private volatile State state = new State(false, false, 0, 0, 0, 0, null);

    RestoreService(RemoteStorage remote, VideoKeys keys, CameraBackup backups, CameraRepository cameras, SegmentRepository segments,
                   MotionEvents events, PhotoUploads photoUploads, RetentionSettings retention) {
        this.photoUploads = photoUploads;
        this.remote = remote;
        this.keys = keys;
        this.backups = backups;
        this.cameras = cameras;
        this.segments = segments;
        this.events = events;
        this.retention = retention;
    }

    public State state() {
        return state;
    }

    /** Checks the code against the store, and then goes on in the background. */
    public synchronized State start(String code) {
        if (state.running()) throw new InputException("The recordings are being restored already.");
        if (!remote.configured()) throw new InputException("First enter the bucket above, and save it.");
        VideoKeys.Key key = VideoKeys.Key.parse(code);
        List<SegmentStore.Item> found = new ArrayList<>();
        try {
            remote.list(RemoteName.folder(key), found::addAll);
            check(key, found);
        } catch (IOException e) {
            throw new InputException("Cannot read the bucket: " + e.getMessage());
        }
        state = new State(true, false, found.size(), 0, 0, 0, null);
        Thread.ofVirtual().name("restore").start(() -> run(key, found));
        return state;
    }

    /** Empty for an object that is not a recording or a photo. */
    private static OptionalLong startedAt(SegmentStore.Item item) {
        String name = RemoteName.inFolder(item.key());
        return PhotoName.matches(name) ? OptionalLong.of(Long.parseLong(name.replaceAll(".*/p(\\d+)_.*", "$1")))
                : RemoteName.parse(name).stream().mapToLong(RemoteName::startedAt).findFirst();
    }

    private void check(VideoKeys.Key key, List<SegmentStore.Item> found) throws IOException {
        SegmentStore.Item sample = found.stream().filter(i -> startedAt(i).isPresent()).findFirst().orElse(null);
        if (sample == null) throw new InputException("This bucket has no recordings for this recovery code. Check the bucket and its folder.");
        VideoCipher.decrypt(key, RemoteName.inFolder(sample.key()), remote.read(sample.key()));
    }

    private void run(VideoKeys.Key key, List<SegmentStore.Item> found) {
        try {
            Set<String> known = new HashSet<>();
            for (Camera c : cameras.all()) known.add(c.id());
            int before = known.size();
            CameraBackup.Backup backup = null;
            try {
                backup = backups.read(key);
            } catch (IOException e) {
                LOG.warn("The store has no camera settings: {}", e.getMessage());
            }
            // Before the recordings: otherwise the retention of this new installation could delete the old ones at once.
            extendRetention(backup, found);
            Set<String> removed = Set.copyOf(segments.removedCameras(Long.MAX_VALUE));
            // The backup of the cameras waits: it must not use the own key for them, and not write an incomplete list with the old one.
            synchronized (backups) {
                if (backup != null) {
                    for (CameraBackup.Saved c : backup.cameras()) {
                        if (!removed.contains(c.id()) && !Camera.isSimulated(c.id()) && known.add(c.id())) backups.restore(c);
                    }
                }
                // From now on, the recordings can be played.
                keys.use(key);
            }
            Map<String, List<Period>> motions = new TreeMap<>();
            List<PhotoUploads.Restored> photos = new ArrayList<>();
            int added = 0;
            for (int i = 0; i < found.size(); i += 1000) {
                List<SegmentRepository.Restored> batch = new ArrayList<>();
                for (SegmentStore.Item item : found.subList(i, Math.min(found.size(), i + 1000))) {
                    RemoteName name = RemoteName.parse(RemoteName.inFolder(item.key())).orElse(null);
                    PhotoName photo = name != null ? null : PhotoName.parse(key, RemoteName.inFolder(item.key())).orElse(null);
                    if (name == null && photo == null) continue;
                    String camera = name != null ? name.cameraId() : photo.cameraId();
                    if (removed.contains(camera) || Camera.isSimulated(camera)) continue;
                    if (known.add(camera)) {
                        // It was removed there, or the settings are missing.
                        cameras.insert(new Camera(camera, camera, "unknown", 554, "/stream1", null, null, false, null,
                                Sensitivity.MEDIUM, Camera.RecordMode.MOTION, true, true));
                    }
                    if (photo != null) {
                        photos.add(new PhotoUploads.Restored(photo, item.key(), item.size()));
                        continue;
                    }
                    batch.add(new SegmentRepository.Restored(name, item.key(), item.size() - VideoCipher.OVERHEAD));
                    if (name.motion()) {
                        motions.computeIfAbsent(name.cameraId(), c -> new ArrayList<>()).add(new Period(name.startedAt(), name.startedAt() + name.durationMs()));
                    }
                }
                added += segments.restore(batch, remote.locks());
                state = new State(true, false, found.size(), added, 0, known.size() - before, null);
            }
            motions.forEach(this::restoreEvents);
            photos.sort(Comparator.comparingLong(p -> p.name().takenAt()));
            int addedPhotos = 0;
            for (int i = 0; i < photos.size(); i += 1000) {
                addedPhotos += photoUploads.restore(photos.subList(i, Math.min(photos.size(), i + 1000)), remote.locks());
                state = new State(true, false, found.size(), added, addedPhotos, known.size() - before, null);
            }
            state = new State(false, true, found.size(), added, addedPhotos, known.size() - before, null);
            LOG.info("Restored {} recordings and {} photos of {} objects from the remote store", added, addedPhotos, found.size());
        } catch (IOException | RuntimeException e) {
            LOG.error("Cannot restore the recordings", e);
            state = new State(false, false, state.found(), state.recordings(), state.photos(), state.cameras(), e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private void extendRetention(CameraBackup.@Nullable Backup backup, List<SegmentStore.Item> found) {
        long days;
        if (backup != null) {
            days = backup.remoteDays();
        } else {
            long oldest = found.stream().flatMapToLong(i -> startedAt(i).stream()).min().orElseThrow();
            days = (System.currentTimeMillis() - oldest) / DAY_MS + 30;
        }
        RetentionSettings.Retention r = retention.get();
        if (days > r.remote().toDays()) retention.set(new RetentionSettings.Retention(r.full(), r.local(), Duration.ofDays(days)));
    }

    /** The recordings that follow each other are one motion. */
    private void restoreEvents(String camera, List<Period> periods) {
        periods.sort(Comparator.comparingLong(Period::from));
        List<Period> motions = new ArrayList<>();
        for (Period p : periods) {
            Period last = motions.isEmpty() ? null : motions.getLast();
            if (last != null && p.from() - last.to() <= GAP_MS) motions.set(motions.size() - 1, new Period(last.from(), Math.max(last.to(), p.to())));
            else motions.add(p);
        }
        for (Period m : motions) events.restore(camera, m.from(), m.to());
    }
}
