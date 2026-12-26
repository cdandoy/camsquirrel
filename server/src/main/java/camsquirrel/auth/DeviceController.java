package camsquirrel.auth;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Status;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

/** QR codes that sign the mobile app in as the person who shows them. */
@Controller("/api/devices/codes")
@ExecuteOn(TaskExecutors.BLOCKING)
class DeviceController {
    private final Invites invites;

    DeviceController(Invites invites) {
        this.invites = invites;
    }

    /** {@code device}: the name of the device that is now signed in, or null. */
    @Serdeable
    record CodeState(@Nullable String device) {
    }

    /** With the password: otherwise anybody at an open browser could give their own phone access for months. */
    @Post
    @Access(Access.Level.USER_WITH_PASSWORD)
    UserController.InviteView create(HttpRequest<?> request) {
        return UserController.InviteView.of(invites.createForDevice(User.of(request)));
    }

    @Get("/{id}")
    @Access(Access.Level.USER)
    CodeState state(HttpRequest<?> request, String id) {
        return new CodeState(invites.device(User.of(request), id));
    }

    @Delete("/{id}")
    @Access(Access.Level.USER)
    @Status(HttpStatus.NO_CONTENT)
    void cancel(HttpRequest<?> request, String id) {
        invites.cancelDevice(User.of(request), id);
    }
}
