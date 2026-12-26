package camsquirrel.media;

import camsquirrel.camera.Camera;
import camsquirrel.camera.CameraRepository;
import camsquirrel.recording.RecordingConfig;
import io.micronaut.context.annotation.Value;
import io.micronaut.json.JsonMapper;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.runtime.server.event.ServerStartupEvent;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs MediaMTX as a child process: configures it, restarts it when it stops, and ends it with the application. */
@Singleton
public class MediaServer {
    private static final Logger LOG = LoggerFactory.getLogger(MediaServer.class);

    /** MediaMTX tries again every 5 s, also after a refused login. Cameras can block an account for that. */
    static final Pattern LOGIN_REFUSED = Pattern.compile("\\[path ([a-z0-9-]+)(?:\\.motion)?] \\[RTSP source] .*\\b401\\b.*");
    static final Pattern CONNECTED = Pattern.compile("\\[path ([a-z0-9-]+)] stream is available.*");

    /** A camera that refused the login. MediaMTX does not know it until {@code retryAt} (epoch milliseconds). */
    public record Refusal(int count, long retryAt) {
    }

    /** A camera that sends video now. {@code kbps} is measured between two calls of MediaMTX, 0 at first. */
    @Serdeable
    public record Stream(@Nullable String videoCodec, int width, int height, @Nullable String audioCodec, long kbps) {
    }

    private record Sample(long bytes, long nanos, long kbps) {
    }

    /** Follows the camera id in the name of the path for the motion detection. A camera id has no dot. */
    private static final String MOTION = ".motion";

    private final MediaConfig config;
    private final RecordingConfig recording;
    private final CameraRepository cameras;
    private final JsonMapper json;
    private final Path dataDir;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final String hookToken = UUID.randomUUID().toString();

    private final Map<String, Refusal> refusals = new ConcurrentHashMap<>();
    private final Map<String, Sample> samples = new ConcurrentHashMap<>();
    private volatile Map<String, Stream> streams = Map.of();

    private volatile boolean stopping;
    private volatile Process process;

    MediaServer(MediaConfig config, RecordingConfig recording, CameraRepository cameras, JsonMapper json,
                @Value("${camsquirrel.data-dir}") String dataDir) {
        this.config = config;
        this.recording = recording;
        this.cameras = cameras;
        this.json = json;
        this.dataDir = Path.of(dataDir).toAbsolutePath();
    }

    public boolean isHookToken(String token) {
        return hookToken.equals(token);
    }

    @EventListener
    void onStartup(ServerStartupEvent event) {
        int port = event.getSource().getPort();
        Thread.ofVirtual().name("mediamtx-supervisor").start(() -> supervise(port));
    }

    @PreDestroy
    void stop() {
        stopping = true;
        Process p = process;
        if (p != null) {
            p.destroy();
            try {
                if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly();
            } catch (InterruptedException e) {
                p.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }
    }

    private void supervise(int serverPort) {
        while (!stopping) {
            try {
                stopLeftover();
                run(serverPort);
            } catch (IOException e) {
                LOG.error("MediaMTX failed: {}", e.getMessage());
            } catch (InterruptedException e) {
                return;
            }
            if (!stopping) {
                LOG.warn("MediaMTX stopped, restart in 3 s");
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    private void run(int serverPort) throws IOException, InterruptedException {
        Path configFile = dataDir.resolve("mediamtx.yml");
        Files.writeString(configFile, configuration(serverPort));
        Process p = new ProcessBuilder(config.binary(), configFile.toString())
                .directory(dataDir.toFile()).redirectErrorStream(true).start();
        process = p;
        if (stopping) p.destroy();
        Files.writeString(pidFile(), Long.toString(p.pid()));
        Thread.ofVirtual().name("mediamtx-log").start(() -> log(p));
        try {
            addCameras(p);
            p.waitFor();
        } finally {
            p.destroy();
        }
    }

    /** The camera addresses contain passwords, so they go through the API and not into the configuration file. */
    private void addCameras(Process p) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (true) {
            try {
                if (call("GET", "/v3/info", null).statusCode() == 200) break;
            } catch (IOException e) {
                if (!p.isAlive()) throw new IOException("MediaMTX ended during its start, see its log above");
            }
            if (System.nanoTime() > deadline) throw new IOException("The MediaMTX API does not answer");
            Thread.sleep(200);
        }
        for (Camera camera : cameras.all()) {
            // After a restart of MediaMTX, a camera that refused the login keeps its waiting time.
            if (camera.enabled() && !refusals.containsKey(camera.id())) add(camera);
        }
    }

    private void add(Camera camera) throws IOException, InterruptedException {
        String body = json.writeValueAsString(Map.of("source", camera.rtspUrl(), "rtspTransport", "tcp", "record", camera.record()));
        HttpResponse<String> response = call("POST", "/v3/config/paths/add/" + camera.id(), body);
        if (response.statusCode() / 100 == 2) LOG.info("Connecting to {}", camera);
        else LOG.error("MediaMTX refused {}: HTTP {}", camera, response.statusCode());
        String motionUrl = camera.motionUrl();
        if (motionUrl != null) {
            // Not recorded, and connected only while the motion detection reads it.
            call("POST", "/v3/config/paths/add/" + camera.id() + MOTION, json.writeValueAsString(
                    Map.of("source", motionUrl, "rtspTransport", "tcp", "record", false, "sourceOnDemand", true)));
        }
    }

    /** The local address of the stream for the motion detection. It has no password. */
    public String motionUrl(Camera camera) {
        return "rtsp://127.0.0.1:" + config.rtspPort() + "/" + camera.id() + (camera.motionUrl() == null ? "" : MOTION);
    }

    public Map<String, Refusal> refusals() {
        return Map.copyOf(refusals);
    }

    /** 1 min, 2 min, 4 min ... and at most 30 min. */
    static Duration retryDelay(int refusalCount) {
        return Duration.ofMinutes(Math.min(30, 1L << Math.min(refusalCount - 1, 5)));
    }

    private void onLogLine(String line) {
        Matcher refused = LOGIN_REFUSED.matcher(line);
        if (refused.find()) {
            String id = refused.group(1);
            Refusal old = refusals.get(id);
            int count = old == null ? 1 : old.count() + 1;
            Duration delay = retryDelay(count);
            refusals.put(id, new Refusal(count, System.currentTimeMillis() + delay.toMillis()));
            LOG.error("Camera {} refused the login. Next attempt in {} min.", id, delay.toMinutes());
            Thread.ofVirtual().name("pause-" + id).start(() -> pause(id));
            return;
        }
        Matcher connected = CONNECTED.matcher(line);
        if (connected.find()) refusals.remove(connected.group(1));
    }

    private void pause(String id) {
        callQuietly("pause", id, () -> {
            call("DELETE", "/v3/config/paths/delete/" + id + MOTION, null);
            call("DELETE", "/v3/config/paths/delete/" + id, null);
        });
    }

    /** Connects again only if this is necessary: the live view must not stop because of the recording. */
    public void change(Camera old, Camera camera) {
        if (needsConnection(old, camera)) {
            apply(camera);
        } else if (old.record() != camera.record() && camera.enabled() && !refusals.containsKey(camera.id())) {
            callQuietly("change", camera.id(), () -> {
                HttpResponse<String> r = call("PATCH", "/v3/config/paths/patch/" + camera.id(), json.writeValueAsString(Map.of("record", camera.record())));
                if (r.statusCode() / 100 != 2) {
                    LOG.warn("MediaMTX cannot change the recording of {}: HTTP {}", camera.id(), r.statusCode());
                    apply(camera);
                }
            });
        }
    }

    static boolean needsConnection(Camera old, Camera camera) {
        return old.enabled() != camera.enabled() || !old.rtspUrl().equals(camera.rtspUrl()) || !Objects.equals(old.motionUrl(), camera.motionUrl());
    }

    /** Starts, restarts or stops the camera after a change of its settings. */
    public void apply(Camera camera) {
        remove(camera.id());
        if (camera.enabled()) callQuietly("start", camera.id(), () -> add(camera));
    }

    public void remove(String id) {
        refusals.remove(id);
        samples.remove(id);
        pause(id);
    }

    @Scheduled(fixedDelay = "5s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void retryRefused() {
        long now = System.currentTimeMillis();
        refusals.forEach((id, refusal) -> {
            if (refusal.retryAt() <= now) retry(id);
        });
    }

    /** Tries the login of a camera again now. The next refusal continues the series of delays. */
    public void retry(String id) {
        cameras.find(id).filter(Camera::enabled).ifPresent(camera -> {
            Refusal waiting = refusals.computeIfPresent(id, (k, r) -> new Refusal(r.count(), Long.MAX_VALUE));
            if (waiting != null) callQuietly("start", id, () -> add(camera));
        });
    }

    @FunctionalInterface
    private interface Call {
        void run() throws IOException, InterruptedException;
    }

    /** MediaMTX can be restarting. It then gets the current cameras at its start, so nothing is lost. */
    private static void callQuietly(String action, String id, Call call) {
        try {
            call.run();
        } catch (IOException e) {
            LOG.warn("Cannot {} {} now: {}", action, id, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The cameras that send video now, by id. */
    public Map<String, Stream> streams() {
        return streams;
    }

    @Scheduled(fixedDelay = "2s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    @SuppressWarnings("unchecked")
    void readStreams() throws InterruptedException {
        Map<String, Stream> result = new HashMap<>();
        try {
            Map<String, Object> paths = json.readValue(call("GET", "/v3/paths/list?itemsPerPage=1000", null).body(), Map.class);
            for (Map<String, Object> path : (List<Map<String, Object>>) paths.getOrDefault("items", List.of())) {
                if (!Boolean.TRUE.equals(path.get("available"))) continue;
                String id = (String) path.get("name");
                if (id.endsWith(MOTION)) continue;
                String video = null;
                String audio = null;
                int width = 0;
                int height = 0;
                for (Map<String, Object> track : (List<Map<String, Object>>) path.getOrDefault("tracks2", List.of())) {
                    String codec = (String) track.get("codec");
                    if (track.get("codecProps") instanceof Map<?, ?> props && props.get("width") instanceof Number w
                            && props.get("height") instanceof Number h) {
                        video = codec;
                        width = w.intValue();
                        height = h.intValue();
                    } else {
                        audio = codec;
                    }
                }
                result.put(id, new Stream(video, width, height, audio, kbps(id, ((Number) path.get("inboundBytes")).longValue())));
            }
        } catch (IOException e) {
            LOG.debug("MediaMTX does not answer", e);
        }
        streams = Map.copyOf(result);
    }

    /** The bit rate over at least 5 s: cameras send in bursts. */
    private long kbps(String id, long bytes) {
        long now = System.nanoTime();
        return samples.compute(id, (k, old) -> {
            if (old == null || bytes < old.bytes()) return new Sample(bytes, now, 0);
            long nanos = now - old.nanos();
            return nanos < 5_000_000_000L ? old : new Sample(bytes, now, (bytes - old.bytes()) * 8_000_000L / nanos);
        }).kbps();
    }

    private HttpResponse<String> call(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + config.apiPort() + path))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String configuration(int serverPort) {
        String recordings = dataDir.resolve("recordings").toString().replace('\\', '/');
        return """
                # Generated by CamSquirrel at each start. Do not edit.
                logLevel: info
                api: true
                apiAddress: 127.0.0.1:%d
                rtsp: true
                rtspTransports: [tcp]
                rtspAddress: 127.0.0.1:%d
                webrtc: true
                webrtcAddress: 127.0.0.1:%d
                webrtcLocalUDPAddress: :%d
                rtmp: false
                hls: false
                srt: false
                moq: false
                playback: false
                authInternalUsers:
                  - user: any
                    pass:
                    ips: ["127.0.0.1", "::1"]
                    permissions:
                      - action: api
                      - action: read
                pathDefaults:
                  record: true
                  recordFormat: fmp4
                  recordPath: '%s/%%path/%%Y-%%m-%%d/%%s-%%f'
                  recordPartDuration: 1s
                  recordSegmentDuration: %ds
                  recordDeleteAfter: 0s
                  runOnRecordSegmentComplete: 'curl -sS -m 10 -o - -H "X-Hook-Token: %s" --data-urlencode "path=$MTX_SEGMENT_PATH" http://127.0.0.1:%d/internal/segments'
                """.formatted(config.apiPort(), config.rtspPort(), config.webrtcPort(), config.webrtcUdpPort(),
                recordings, recording.segmentDuration().toSeconds(), hookToken, serverPort);
    }

    private Path pidFile() {
        return dataDir.resolve("mediamtx.pid");
    }

    /** After a crash of the application, the previous MediaMTX can still run and hold the ports. */
    private void stopLeftover() throws IOException, InterruptedException {
        if (!Files.exists(pidFile())) return;
        String pid = Files.readString(pidFile()).trim();
        Path binary = Path.of(config.binary()).getFileName();
        if (pid.matches("\\d+")) {
            ProcessHandle.of(Long.parseLong(pid))
                    .filter(h -> h.info().command().map(c -> Path.of(c).getFileName().equals(binary)).orElse(false))
                    .ifPresent(h -> {
                        LOG.warn("Stopping MediaMTX {} of the previous run", pid);
                        h.destroy();
                        h.onExit().orTimeout(5, TimeUnit.SECONDS).exceptionally(e -> h).join();
                    });
        }
        Files.deleteIfExists(pidFile());
    }

    private void log(Process p) {
        Logger log = LoggerFactory.getLogger("mediamtx");
        try (BufferedReader reader = p.inputReader()) {
            for (String line; (line = reader.readLine()) != null; ) {
                log.info(line);
                onLogLine(line);
            }
        } catch (IOException e) {
            log.debug("End of the MediaMTX log", e);
        }
    }
}
