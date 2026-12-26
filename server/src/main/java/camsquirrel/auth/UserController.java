package camsquirrel.auth;

import camsquirrel.InputException;
import camsquirrel.media.LiveSessions;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.Status;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.List;

/** Only for administrators. */
@Controller("/api")
@ExecuteOn(TaskExecutors.BLOCKING)
class UserController {
    private final UserRepository users;
    private final Invites invites;
    private final LiveSessions live;
    private final LoginLimit limit;

    UserController(UserRepository users, Invites invites, LiveSessions live, LoginLimit limit) {
        this.limit = limit;
        this.users = users;
        this.invites = invites;
        this.live = live;
    }

    @Serdeable
    record UserView(long id, String name, boolean admin, boolean allCameras, List<String> cameras, boolean locked) {
        static UserView of(User u, boolean locked) {
            return new UserView(u.id(), u.name(), u.admin(), u.allCameras(), u.cameras().stream().sorted().toList(), locked);
        }
    }

    @Serdeable
    record NewUser(@Nullable String name, @Nullable String password, @Nullable Permissions permissions) {
        @Override
        public String toString() {
            return "NewUser[" + name + "]";
        }
    }

    /** {@code userId}: a new password for this user. Null: a new user. */
    @Serdeable
    record InviteInput(@Nullable Long userId) {
    }

    /** {@code address}: of the server in the network. A page that is open on the server itself only knows 127.0.0.1. */
    @Serdeable
    record InviteView(String id, String token, long expiresAt, @Nullable String address) {
        static InviteView of(Invites.Created c) {
            return new InviteView(c.id(), c.token(), c.expiresAt(), networkAddress());
        }
    }

    @Serdeable
    record ProgressView(Invites.State state, @Nullable String name, boolean permitted) {
        static ProgressView of(Invites.Progress p) {
            return new ProgressView(p.state(), p.name(), p.permitted());
        }
    }

    @Get("/users")
    List<UserView> list() {
        List<String> locked = limit.lockedNames();
        return users.all().stream().map(u -> UserView.of(u, locked.contains(u.name()))).toList();
    }

    @Post("/users")
    UserView add(@Body NewUser in) {
        if (in.permissions() == null) throw new InputException("The permissions are missing.");
        String name = UserRepository.checkedName(in.name());
        return UserView.of(users.insert(name, Passwords.hash(Passwords.checked(in.password())), in.permissions()), false);
    }

    /** After too many wrong passwords. */
    @Post("/users/{id}/unlock")
    @Status(HttpStatus.NO_CONTENT)
    void unlock(long id) {
        users.find(id).ifPresent(u -> limit.clear(u.name()));
    }

    @Put("/users/{id}/permissions")
    @Status(HttpStatus.NO_CONTENT)
    void permissions(long id, @Body Permissions in) {
        users.setPermissions(id, in);
        if (!in.admin()) invites.cancelAll(id);
        live.end(id);
    }

    @Delete("/users/{id}")
    @Status(HttpStatus.NO_CONTENT)
    void remove(HttpRequest<?> request, long id) {
        if (User.of(request).id() == id) throw new InputException("You cannot remove yourself. Another administrator can do it.");
        users.delete(id);
        invites.cancelAll(id);
        live.end(id);
    }

    @Post("/invites")
    InviteView invite(HttpRequest<?> request, @Body InviteInput in) {
        return InviteView.of(invites.create(User.of(request), in.userId()));
    }

    @Get("/invites/{id}")
    ProgressView progress(String id) {
        return ProgressView.of(invites.progress(id));
    }

    @Put("/invites/{id}/permissions")
    ProgressView permit(String id, @Body Permissions in) {
        return ProgressView.of(invites.permit(id, in));
    }

    @Delete("/invites/{id}")
    @Status(HttpStatus.NO_CONTENT)
    void cancel(String id) {
        invites.cancel(id);
    }

    /** The address of the adapter that leads to the internet. This sends nothing: UDP has no connection. */
    private static @Nullable String networkAddress() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(new InetSocketAddress(InetAddress.ofLiteral("192.0.2.1"), 9));
            InetAddress address = socket.getLocalAddress();
            return address.isAnyLocalAddress() || address.isLoopbackAddress() ? null : address.getHostAddress();
        } catch (SocketException | java.io.UncheckedIOException e) {
            return null;
        }
    }
}
