package camsquirrel.camera;

import camsquirrel.auth.Access;
import camsquirrel.auth.User;
import camsquirrel.media.MediaServer;
import camsquirrel.motion.MotionService;
import camsquirrel.motion.MotionZones;
import camsquirrel.motion.Sensitivity;
import camsquirrel.motion.Zone;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Error;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Patch;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.Status;
import io.micronaut.http.exceptions.HttpStatusException;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;

@Controller("/api/cameras")
@ExecuteOn(TaskExecutors.BLOCKING)
class CameraController {
    private final CameraRepository repository;
    private final MediaServer mediaServer;
    private final MotionService motion;
    private final MotionZones zones;

    CameraController(CameraRepository repository, MediaServer mediaServer, MotionService motion, MotionZones zones) {
        this.zones = zones;
        this.motion = motion;
        this.repository = repository;
        this.mediaServer = mediaServer;
    }

    enum State { ONLINE, OFFLINE, LOGIN_REFUSED, DISABLED }

    /**
     * Never contains the password. {@code loginRetryAt} is set with LOGIN_REFUSED (epoch milliseconds).
     * {@code motionWatching}: the motion detection receives pictures now.
     */
    @Serdeable
    record CameraView(String id, String name, String host, int port, String path, @Nullable String username,
                      boolean hasPassword, boolean enabled, boolean readOnly, State state, @Nullable Long loginRetryAt,
                      MediaServer.@Nullable Stream stream, @Nullable String motionPath, Sensitivity sensitivity,
                      Camera.RecordMode recordMode, boolean recordSound, boolean record, boolean motionWatching, boolean moving) {
        CameraView withoutAddress() {
            return new CameraView(id, name, "", 0, "", null, false, enabled, readOnly, state, loginRetryAt, stream, null, sensitivity,
                    recordMode, recordSound, record, motionWatching, moving);
        }
    }

    /** {@code password}: null keeps the stored one. Without a username, the camera has no login. */
    @Serdeable
    record CameraInput(@Nullable String name, @Nullable String host, @Nullable Integer port, @Nullable String path,
                       @Nullable String username, @Nullable String password, @Nullable Boolean enabled,
                       @Nullable String motionPath, @Nullable Sensitivity sensitivity, Camera.@Nullable RecordMode recordMode, @Nullable Boolean recordSound,
                       @Nullable Boolean record) {
        CameraInput withName(String name) {
            return new CameraInput(name, host, port, path, username, password, enabled, motionPath, sensitivity, recordMode, recordSound, record);
        }
    }

    /** null: no change. */
    @Serdeable
    record SwitchInput(@Nullable Boolean enabled, @Nullable Boolean record, @Nullable Boolean recordSound) {
    }

    /** {@code id}: the edited camera, to use its stored password if the input has none. */
    @Serdeable
    record TestInput(@Nullable String id, CameraInput camera) {
    }

    @Serdeable
    record TestResult(boolean works, String message) {
    }

    /** Only the cameras of the user. The address and the login are for administrators. */
    @Get
    @Access(Access.Level.USER)
    List<CameraView> list(HttpRequest<?> request) {
        User user = User.of(request);
        Map<String, MediaServer.Stream> streams = mediaServer.streams();
        Map<String, MediaServer.Refusal> refusals = mediaServer.refusals();
        return repository.all().stream().filter(c -> user.canSee(c.id()))
                .map(c -> view(c, c.enabled() ? streams.get(c.id()) : null, refusals.get(c.id())))
                .map(v -> user.admin() ? v : v.withoutAddress()).toList();
    }

    private CameraView view(Camera c, MediaServer.@Nullable Stream stream, MediaServer.@Nullable Refusal refusal) {
        State state = !c.enabled() ? State.DISABLED : stream != null ? State.ONLINE
                : refusal != null ? State.LOGIN_REFUSED : State.OFFLINE;
        return new CameraView(c.id(), c.name(), c.host(), c.port(), c.path(), c.username(), c.password() != null, c.enabled(),
                c.readOnly(), state, state == State.LOGIN_REFUSED ? refusal.retryAt() : null, stream,
                c.motionPath(), c.sensitivity(), c.recordMode(), c.recordSound(), c.record(), motion.isWatching(c.id()), motion.isMoving(c.id()));
    }

    @Post
    HttpResponse<CameraView> add(@Body CameraInput input) {
        Camera camera = validate(freeId(input.name()), input, null);
        repository.insert(camera);
        mediaServer.apply(camera);
        return HttpResponse.created(view(camera, null, null));
    }

    /** Tries the address, the login and the streams, and saves nothing. */
    @Post("/test")
    TestResult test(@Body TestInput in) {
        String stored = in.id() == null ? null : repository.find(in.id()).map(Camera::password).orElse(null);
        Camera camera = validate("test", in.camera().withName("Test"), stored);
        CameraTester.Result stream = CameraTester.test(camera, camera.path());
        if (stream.problem() != null) return new TestResult(false, stream.problem());
        if (camera.motionUrl() != null) {
            String problem = CameraTester.test(camera, camera.motionPath()).problem();
            if (problem != null) return new TestResult(false, "The recorded stream works, but not the one for the motion detection. " + problem);
        }
        return new TestResult(true, "The camera works: " + stream.video() + " video, " + (stream.sound() == null ? "no" : stream.sound()) + " sound.");
    }

    @Put("/{id}")
    CameraView edit(String id, @Body CameraInput input) {
        return change(id, old -> validate(id, input, old.password()));
    }

    /** Each switch of the page changes only its own value. */
    @Patch("/{id}")
    CameraView change(String id, @Body SwitchInput in) {
        return change(id, old -> old.withSwitches(or(in.enabled(), old.enabled()), or(in.record(), old.record()), or(in.recordSound(), old.recordSound())));
    }

    private static boolean or(@Nullable Boolean value, boolean otherwise) {
        return value == null ? otherwise : value;
    }

    private synchronized CameraView change(String id, UnaryOperator<Camera> change) {
        Camera old = editable(id);
        Camera camera = change.apply(old);
        repository.update(camera);
        mediaServer.change(old, camera);
        return view(camera, null, null);
    }

    /** Where motion counts. An empty list: in the whole picture. */
    @Get("/{id}/zones")
    List<Zone> zones(String id) {
        return zones.of(editable(id).id());
    }

    @Put("/{id}/zones")
    @Status(HttpStatus.NO_CONTENT)
    void setZones(String id, @Body List<Zone> in) {
        zones.set(editable(id).id(), in);
    }

    /** Also deletes the recordings, in the background. */
    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    void remove(String id) {
        editable(id);
        repository.delete(id);
        mediaServer.remove(id);
    }

    /** All cameras, in their new order. */
    @Post("/order")
    @Status(HttpStatus.NO_CONTENT)
    void reorder(@Body List<String> ids) {
        repository.reorder(ids);
    }

    @Post("/{id}/retry")
    @Access(Access.Level.ADMIN)
    @Status(HttpStatus.NO_CONTENT)
    void retry(String id) {
        mediaServer.retry(id);
    }

    @Error
    HttpResponse<Map<String, String>> invalid(IllegalArgumentException e) {
        return HttpResponse.badRequest(Map.of("message", e.getMessage()));
    }

    private Camera editable(String id) {
        Camera camera = repository.find(id).orElseThrow(() -> new HttpStatusException(HttpStatus.NOT_FOUND, "No such camera"));
        if (camera.readOnly()) throw new IllegalArgumentException("This camera comes from the configuration file.");
        return camera;
    }

    static Camera validate(String id, CameraInput in, @Nullable String storedPassword) {
        String name = trim(in.name());
        String host = trim(in.host());
        String path = trim(in.path());
        int port = in.port() == null ? 554 : in.port();
        if (name == null || name.length() > 60) throw new IllegalArgumentException("Enter a name of 1 to 60 characters.");
        if (host == null || !host.matches("[A-Za-z0-9.-]+|\\[[0-9A-Fa-f:.]+]")) {
            throw new IllegalArgumentException("Enter the IP address or the host name of the camera.");
        }
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Enter a port from 1 to 65535.");
        String motionPath = trim(in.motionPath());
        if (path == null) path = "/";
        if (!path.matches("/[^\\s@]*") || motionPath != null && !motionPath.matches("/[^\\s@]*")) throw new IllegalArgumentException("A stream path starts with / and has no spaces.");
        Sensitivity sensitivity = in.sensitivity() == null ? Sensitivity.MEDIUM : in.sensitivity();
        Camera.RecordMode mode = in.recordMode() == null ? sensitivity == Sensitivity.OFF ? Camera.RecordMode.ALL : Camera.RecordMode.MOTION : in.recordMode();
        if (mode == Camera.RecordMode.MOTION && sensitivity == Sensitivity.OFF) {
            throw new IllegalArgumentException("To record only motion, turn the motion detection on.");
        }
        String username = trim(in.username());
        String password = username == null ? null : in.password() == null ? storedPassword : in.password();
        return new Camera(id, name, host, port, path, username, password, in.enabled() == null || in.enabled(),
                motionPath, sensitivity, mode, in.recordSound() == null || in.recordSound(),
                in.record() == null || in.record());
    }

    private String freeId(@Nullable String name) {
        String base = slug(name == null ? "" : name);
        String id = base;
        for (int i = 2; id.equals(Camera.SIMULATED) || repository.isUsed(id); i++) id = base + "-" + i;
        return id;
    }

    static String slug(String name) {
        String ascii = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        String slug = ascii.replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return slug.isEmpty() ? "camera" : slug;
    }

    private static @Nullable String trim(@Nullable String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
