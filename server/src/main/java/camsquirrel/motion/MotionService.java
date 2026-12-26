package camsquirrel.motion;

import camsquirrel.camera.Camera;
import camsquirrel.camera.CameraRepository;
import camsquirrel.media.MediaServer;
import camsquirrel.recording.RecordingFilter;
import camsquirrel.recording.Segment;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** Runs one FFmpeg per online camera and looks for motion in its pictures. */
@Singleton
public class MotionService implements RecordingFilter {
    private static final Logger LOG = LoggerFactory.getLogger(MotionService.class);
    private static final int PICTURE = MotionDetector.WIDTH * MotionDetector.HEIGHT;
    private static final long RESTART_MS = 5_000;

    private final MotionConfig config;
    private final CameraRepository cameras;
    private final MediaServer mediaServer;
    private final MotionEvents events;
    private final MotionZones zones;
    private final Map<String, Worker> workers = new ConcurrentHashMap<>();
    private volatile boolean stopping;

    MotionService(MotionConfig config, CameraRepository cameras, MediaServer mediaServer, MotionEvents events, MotionZones zones) {
        this.config = config;
        this.cameras = cameras;
        this.mediaServer = mediaServer;
        this.events = events;
        this.zones = zones;
    }

    /** Starts and stops the workers, so that they follow the state and the settings of the cameras. */
    @Scheduled(fixedDelay = "2s", initialDelay = "3s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    synchronized void followCameras() {
        if (stopping) return;
        Map<String, MediaServer.Stream> online = mediaServer.streams();
        Map<String, Camera> wanted = new HashMap<>();
        for (Camera c : cameras.all()) {
            if (c.enabled() && c.sensitivity() != Sensitivity.OFF && online.containsKey(c.id())) wanted.put(c.id(), c);
        }
        workers.forEach((id, worker) -> {
            Camera camera = wanted.get(id);
            // A stopped worker stays in the map: it knows what it saw until its end.
            if (camera == null || !worker.fits(camera)) worker.stop();
        });
        Map<String, List<Zone>> allZones = zones.all();
        wanted.forEach((id, camera) -> {
            Worker old = workers.get(id);
            if (old == null || !old.isRunning() && System.currentTimeMillis() - old.endedAt > RESTART_MS) {
                Worker worker = new Worker(camera);
                workers.put(id, worker);
                worker.watch.setZones(allZones.getOrDefault(id, List.of()));
                worker.start();
            } else {
                old.watch.setZones(allZones.getOrDefault(id, List.of()));
            }
        });
    }

    @PreDestroy
    synchronized void close() {
        stopping = true;
        workers.values().forEach(Worker::stop);
    }

    public boolean isWatching(String cameraId) {
        Worker worker = workers.get(cameraId);
        return worker != null && worker.isRunning() && worker.watch.seesPictures();
    }

    public boolean isMoving(String cameraId) {
        Worker worker = workers.get(cameraId);
        return worker != null && worker.isRunning() && worker.watch.moving();
    }

    /** A removed camera has no switch any more: no sound. */
    @Override
    public boolean recordsSound(String cameraId) {
        return cameras.find(cameraId).map(Camera::recordSound).orElse(false);
    }

    @Override
    public boolean onlyMotion(String cameraId) {
        return cameras.find(cameraId).map(c -> c.recordMode() == Camera.RecordMode.MOTION).orElse(false);
    }

    @Override
    public boolean hasMotion(String cameraId, long from, long to) {
        return !events.between(cameraId, from, to, 1).isEmpty();
    }

    /** Also true if the detection did not see the whole period: it is better to keep too much. */
    @Override
    public boolean keep(Segment s) {
        long from = s.startedAt() - marginMs();
        long to = s.startedAt() + s.durationMs() + marginMs();
        Worker worker = workers.get(s.cameraId());
        if (worker == null || !worker.watch.covered(from, to)) return true;
        return hasMotion(s.cameraId(), from, to);
    }

    @Override
    public long marginMs() {
        return config.margin().toMillis();
    }

    private final class Worker {
        final Camera camera;
        final MotionWatch watch;
        volatile long endedAt;
        private volatile boolean stopped;
        private volatile Process process;

        Worker(Camera camera) {
            this.camera = camera;
            this.watch = new MotionWatch(camera.id(), camera.sensitivity(), events, Clock.systemUTC());
        }

        /** The other settings have no influence on the detection. */
        boolean fits(Camera c) {
            return c.sensitivity() == camera.sensitivity() && c.rtspUrl().equals(camera.rtspUrl()) && Objects.equals(c.motionUrl(), camera.motionUrl());
        }

        boolean isRunning() {
            return endedAt == 0;
        }

        void start() {
            Thread.ofPlatform().daemon().name("motion-" + camera.id()).start(this::run);
        }

        void stop() {
            stopped = true;
            Process p = process;
            if (p != null) p.destroyForcibly();
        }

        private void run() {
            Process p = null;
            try {
                p = new ProcessBuilder(command()).redirectError(ProcessBuilder.Redirect.PIPE).start();
                process = p;
                if (stopped) return;
                Process started = p;
                StringBuffer lastError = new StringBuffer();
                Thread.ofVirtual().start(() -> started.errorReader().lines().forEach(line -> {
                    lastError.setLength(0);
                    lastError.append(line);
                }));
                InputStream in = p.getInputStream();
                byte[] picture = new byte[PICTURE];
                boolean first = true;
                while (!stopped && in.readNBytes(picture, 0, PICTURE) == PICTURE) {
                    if (first) LOG.info("Motion detection of {} started", camera.id());
                    first = false;
                    watch.accept(picture);
                }
                if (!stopped) LOG.warn("Motion detection of {} ended, restart: {}", camera.id(), lastError);
            } catch (IOException e) {
                if (!stopped) LOG.error("Motion detection of {} does not work: {}", camera.id(), e.getMessage());
            } catch (RuntimeException e) {
                LOG.error("Motion detection of {} failed", camera.id(), e);
            } finally {
                if (p != null) p.destroyForcibly();
                endedAt = System.currentTimeMillis();
            }
        }

        private List<String> command() {
            return List.of(config.ffmpeg(), "-nostdin", "-loglevel", "error", "-threads", "1",
                    "-rtsp_transport", "tcp", "-timeout", "15000000", "-i", mediaServer.motionUrl(camera),
                    "-an", "-vf", "fps=5,scale=" + MotionDetector.WIDTH + ":" + MotionDetector.HEIGHT + ":flags=area,format=gray",
                    "-f", "rawvideo", "-");
        }
    }
}
