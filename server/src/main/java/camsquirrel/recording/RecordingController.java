package camsquirrel.recording;

import camsquirrel.auth.Access;
import camsquirrel.auth.User;
import camsquirrel.media.MediaServer;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

@Controller
@ExecuteOn(TaskExecutors.BLOCKING)
class RecordingController {
    private static final Logger LOG = LoggerFactory.getLogger(RecordingController.class);

    /** It is made in memory. */
    private static final long MAX_VIDEO_MS = Duration.ofMinutes(10).toMillis();
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss").withZone(ZoneId.systemDefault());

    private final SegmentRepository repository;
    private final RecordingService service;
    private final MediaServer mediaServer;
    private final SoundConverter sound;

    RecordingController(SegmentRepository repository, RecordingService service, MediaServer mediaServer, SoundConverter sound) {
        this.sound = sound;
        this.repository = repository;
        this.service = service;
        this.mediaServer = mediaServer;
    }

    @Serdeable
    record SegmentView(long id, long startedAt, long durationMs, long size, boolean local, boolean remote) {
    }

    /** {@code from} and {@code to} are epoch milliseconds. */
    @Get("/api/cameras/{cameraId}/segments")
    @Access(Access.Level.USER)
    List<SegmentView> segments(HttpRequest<?> request, String cameraId, @QueryValue long from, @QueryValue long to) {
        User.of(request).requireCamera(cameraId);
        return repository.between(cameraId, from, to).stream()
                .map(s -> new SegmentView(s.id(), s.startedAt(), s.durationMs(), s.size(), s.local(), s.remote())).toList();
    }

    /** For a time bar: where there is something to play. {@code from} and {@code to} are epoch milliseconds. */
    @Get("/api/cameras/{cameraId}/recorded")
    @Access(Access.Level.USER)
    SegmentRepository.Recorded recorded(HttpRequest<?> request, String cameraId, @QueryValue long from, @QueryValue long to) {
        User.of(request).requireCamera(cameraId);
        return repository.recorded(cameraId, from, to);
    }

    /**
     * If {@code to} is in the future, the playlist grows with the recording. {@code from} must then be recent: a segment
     * must not disappear from an open playlist, and those without motion are deleted after one hour or more.
     *
     * @param aac the sound as AAC, for the mobile app
     */
    @Get("/api/cameras/{cameraId}/playlist.m3u8")
    @Produces("application/vnd.apple.mpegurl")
    @Access(Access.Level.USER)
    HttpResponse<String> playlist(HttpRequest<?> request, String cameraId, @QueryValue long from, @QueryValue long to,
                                  @QueryValue(defaultValue = "false") boolean aac) {
        User.of(request).requireCamera(cameraId);
        boolean open = to > System.currentTimeMillis();
        List<Segment> segments = repository.between(cameraId, from, to);
        return segments.isEmpty() ? HttpResponse.notFound() : HttpResponse.ok(HlsPlaylist.of(segments, open, aac));
    }

    @Get("/api/segments/{id}/init.mp4")
    @Produces("video/mp4")
    @Access(Access.Level.USER)
    HttpResponse<byte[]> init(HttpRequest<?> request, long id, @QueryValue(defaultValue = "false") boolean silence,
                              @QueryValue(defaultValue = "false") boolean aac) throws IOException {
        Segment s = repository.find(id).filter(x -> User.of(request).canSee(x.cameraId())).orElse(null);
        return s == null ? HttpResponse.notFound() : playable(s, true, silence, aac);
    }

    @Get("/api/segments/{id}/media.m4s")
    @Produces("video/iso.segment")
    @Access(Access.Level.USER)
    HttpResponse<byte[]> media(HttpRequest<?> request, long id, @QueryValue(defaultValue = "false") boolean silence,
                              @QueryValue(defaultValue = "false") boolean aac) throws IOException {
        Segment s = repository.find(id).filter(x -> User.of(request).canSee(x.cameraId())).orElse(null);
        return s == null ? HttpResponse.notFound() : playable(s, false, silence, aac);
    }

    /** A file to keep or to give to the police. The recordings in the remote store are encrypted. */
    @Get("/api/cameras/{cameraId}/video.mp4")
    @Produces("video/mp4")
    @Access(Access.Level.USER)
    HttpResponse<byte[]> video(HttpRequest<?> request, String cameraId, @QueryValue long from, @QueryValue long to) throws IOException {
        User.of(request).requireCamera(cameraId);
        long end = Math.min(to, from + MAX_VIDEO_MS);
        List<Segment> segments = repository.between(cameraId, from, end);
        if (segments.isEmpty()) return HttpResponse.notFound();
        Segment first = segments.getFirst(), last = segments.getLast();
        long start = Math.max(from, first.startedAt());
        byte[] video = sound.join(segments.stream().map(s -> (SoundConverter.Source) () -> service.read(s, 0, Math.toIntExact(s.size())).bytes()).toList(),
                start - first.startedAt(), Math.min(end - last.startedAt(), last.durationMs()));
        String name = cameraId + "-" + NAME.format(Instant.ofEpochMilli(start)) + ".mp4";
        return HttpResponse.ok(video).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"");
    }

    /**
     * The header of the file, or the rest. If the sound must change and FFmpeg fails, the video plays without sound.
     *
     * @param silence add a silent track to a segment without sound
     */
    private HttpResponse<byte[]> playable(Segment s, boolean header, boolean silence, boolean aac) throws IOException {
        silence &= !s.hasSound();
        if (s.pcmTrack() > 0 || silence || aac && s.hasSound()) {
            try {
                SoundConverter.Playable p = sound.playable(s.id(), silence, aac, () -> service.read(s, 0, Math.toIntExact(s.size())).bytes());
                return HttpResponse.ok(header ? p.init() : p.media());
            } catch (IOException e) {
                LOG.warn("Segment {} plays without sound: {}", s.relPath(), e.getMessage());
            }
        }
        byte[] bytes = header ? service.read(s, 0, Math.toIntExact(s.initSize())).bytes()
                : service.read(s, s.initSize(), Math.toIntExact(s.size() - s.initSize())).bytes();
        if (s.pcmTrack() > 0) Fmp4Info.hideTrack(bytes, s.pcmTrack());
        return HttpResponse.ok(bytes);
    }

    /** MediaMTX calls this when a file is complete. Its token replaces the login. */
    @Access(Access.Level.PUBLIC)
    @Post("/internal/segments")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    HttpResponse<?> complete(@Header("X-Hook-Token") String token, @Body Map<String, String> form) throws IOException {
        if (!mediaServer.isHookToken(token)) return HttpResponse.unauthorized();
        service.register(Path.of(form.get("path")));
        return HttpResponse.noContent();
    }
}
