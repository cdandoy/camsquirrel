package camsquirrel.camera;

import camsquirrel.motion.Sensitivity;
import io.micronaut.context.annotation.EachProperty;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.bind.annotation.Bindable;
import org.jspecify.annotations.Nullable;

/** A camera of the configuration file. It is copied to the database one time; the database is then the reference. */
@EachProperty("camsquirrel.cameras")
record CameraConfig(
        @Parameter String id,
        @Nullable String name,
        String host,
        @Bindable(defaultValue = "554") int port,
        @Bindable(defaultValue = "/stream1") String path,
        @Nullable String username,
        @Nullable String password,
        @Nullable String motionPath) {

    CameraConfig {
        if (!id.matches("[a-z0-9][a-z0-9-]*")) {
            throw new IllegalArgumentException("Camera id '" + id + "': use only a-z, 0-9 and '-'");
        }
    }

    Camera toCamera() {
        return new Camera(id, name == null ? id : name, host, port, path, username, password, true,
                motionPath, Sensitivity.MEDIUM, Camera.RecordMode.MOTION, true, true);
    }

    @Override
    public String toString() {
        return "CameraConfig[" + id + "]";
    }
}
