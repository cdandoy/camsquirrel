package camsquirrel.camera;

import camsquirrel.motion.Sensitivity;
import org.jspecify.annotations.Nullable;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The id never changes: it is also the MediaMTX path and the folder name of the recordings.
 *
 * @param record     false: only the live view and the motion detection
 * @param motionPath the low-quality stream for the motion detection, or null to use the recorded stream
 */
public record Camera(String id, String name, String host, int port, String path,
                     @Nullable String username, @Nullable String password, boolean enabled,
                     @Nullable String motionPath, Sensitivity sensitivity, RecordMode recordMode, boolean recordSound, boolean record) {
    public enum RecordMode { ALL, MOTION }

    /** The streams /stream1, /stream2 ... of compose.yaml. Not "simulated-2": a camera of the user can have that id. */
    static final List<String> SIMULATED = List.of("simulated", "simulated2", "simulated3");

    public static boolean isSimulated(String id) {
        return SIMULATED.contains(id);
    }

    /** Comes from the configuration and not from the database, so it cannot be edited. */
    public boolean readOnly() {
        return isSimulated(id);
    }

    public Camera withSwitches(boolean enabled, boolean record, boolean recordSound) {
        return new Camera(id, name, host, port, path, username, password, enabled, motionPath, sensitivity, recordMode, recordSound, record);
    }

    /** Contains the password: do not log it. */
    public String rtspUrl() {
        return url(path);
    }

    /** Like {@link #rtspUrl()}. Null if the detection uses the recorded stream. */
    public @Nullable String motionUrl() {
        return motionPath == null || motionPath.equals(path) || sensitivity == Sensitivity.OFF ? null : url(motionPath);
    }

    private String url(String path) {
        String login = username == null ? "" : encode(username) + ":" + encode(password == null ? "" : password) + "@";
        return "rtsp://" + login + host + ":" + port + path;
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Override
    public String toString() {
        return id + " (" + host + ":" + port + path + ")";
    }
}
