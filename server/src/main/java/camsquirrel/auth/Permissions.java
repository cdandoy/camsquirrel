package camsquirrel.auth;

import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** {@code cameras} counts only for a user who is not an administrator and does not see all cameras. */
@Serdeable
record Permissions(boolean admin, boolean allCameras, @Nullable List<String> cameras) {
    static final Permissions ADMIN = new Permissions(true, true, List.of());

    List<String> list() {
        return admin || allCameras || cameras == null ? List.of() : cameras.stream().filter(c -> c.matches("[a-z0-9-]+")).distinct().toList();
    }
}
