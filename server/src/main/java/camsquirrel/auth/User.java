package camsquirrel.auth;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.exceptions.HttpStatusException;

import java.util.Set;

/** An administrator can do everything. The others only watch their cameras, live and recorded. */
public record User(long id, String name, boolean admin, boolean allCameras, Set<String> cameras) {
    static final String ATTRIBUTE = "camsquirrel.user";

    /** The user of a request that passed the {@link AuthFilter}. */
    public static User of(HttpRequest<?> request) {
        return request.getAttribute(ATTRIBUTE, User.class)
                .orElseThrow(() -> new HttpStatusException(HttpStatus.UNAUTHORIZED, "Sign in first."));
    }

    public boolean canSee(String cameraId) {
        return admin || allCameras || cameras.contains(cameraId);
    }

    /** The answer is the same as for a camera that does not exist. */
    public void requireCamera(String cameraId) {
        if (!canSee(cameraId)) throw new HttpStatusException(HttpStatus.NOT_FOUND, "Not found");
    }
}
