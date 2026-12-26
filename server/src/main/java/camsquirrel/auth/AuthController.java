package camsquirrel.auth;

import camsquirrel.InputException;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.Status;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

import java.io.IOException;

/** The login, and everything that a person can do before it. */
@Controller("/api/auth")
@ExecuteOn(TaskExecutors.BLOCKING)
class AuthController {
    private final UserRepository users;
    private final Sessions sessions;
    private final FileCode fileCode;
    private final LoginLimit limit;
    private final Invites invites;
    private final PasswordCheck passwords;

    AuthController(UserRepository users, Sessions sessions, FileCode fileCode, LoginLimit limit, Invites invites, PasswordCheck passwords) {
        this.users = users;
        this.sessions = sessions;
        this.fileCode = fileCode;
        this.limit = limit;
        this.invites = invites;
        this.passwords = passwords;
    }

    @Serdeable
    record Me(long id, String name, boolean admin) {
        static Me of(User u) {
            return new Me(u.id(), u.name(), u.admin());
        }
    }

    /**
     * {@code setup}: there is no user, create the first one. {@code setupCode}: this needs the code of the file, because
     * the browser is on another computer. Otherwise anybody in the network could be the first.
     */
    @Serdeable
    record StateView(boolean setup, boolean setupCode, @Nullable Me user, long unlockedSeconds) {
    }

    @Serdeable
    record Credentials(@Nullable String name, @Nullable String password, @Nullable String code) {
        @Override
        public String toString() {
            return "Credentials[" + name + "]";
        }
    }

    @Serdeable
    record NewPassword(@Nullable String current, @Nullable String password) {
        @Override
        public String toString() {
            return "NewPassword[]";
        }
    }

    @Serdeable
    record Token(@Nullable String token, @Nullable String device) {
        @Override
        public String toString() {
            return "Token[" + device + "]";
        }
    }

    @Serdeable
    record Claim(@Nullable String claim, @Nullable String name, @Nullable String password) {
        @Override
        public String toString() {
            return "Claim[" + name + "]";
        }
    }

    @Serdeable
    record Join(@Nullable String claim, Invites.State state, @Nullable String name, Invites.Kind kind) {
        static Join of(@Nullable String claim, Invites.Progress p) {
            return new Join(claim, p.state(), p.name(), p.kind());
        }
    }

    @Get("/state")
    @Access(Access.Level.PUBLIC)
    StateView state(HttpRequest<?> request) {
        boolean setup = users.isEmpty();
        return new StateView(setup, setup && !Client.isThisComputer(request), request.getAttribute(User.ATTRIBUTE, User.class).map(Me::of).orElse(null),
                sessions.unlockedSeconds(request));
    }

    /** The password again, before a change of an administrator, or a QR code for another device. */
    @Post("/unlock")
    @Access(Access.Level.USER)
    @Status(HttpStatus.NO_CONTENT)
    void unlock(HttpRequest<?> request, @Body Credentials in) {
        passwords.require(User.of(request), in.password() == null ? "" : in.password());
        sessions.unlock(request);
    }

    @Post("/lock")
    @Access(Access.Level.ADMIN)
    @Status(HttpStatus.NO_CONTENT)
    void lock(HttpRequest<?> request) {
        sessions.lock(request);
    }

    /** Writes the file for {@link #setup} or {@link #reset}. */
    @Post("/code")
    @Access(Access.Level.PUBLIC)
    @Status(HttpStatus.NO_CONTENT)
    void code() throws IOException {
        fileCode.write();
    }

    @Post("/setup")
    @Access(Access.Level.PUBLIC)
    HttpResponse<Me> setup(HttpRequest<?> request, @Body Credentials in) {
        if (!users.isEmpty()) throw new InputException("The first account exists already.");
        boolean code = !Client.isThisComputer(request);
        if (code) fileCode.check(in.code());
        String name = UserRepository.checkedName(in.name());
        User user = users.insertFirst(name, Passwords.hash(Passwords.checked(in.password())));
        if (code) fileCode.used();
        return sessions.start(request, user, HttpResponse.ok(Me.of(user)));
    }

    @Post("/login")
    @Access(Access.Level.PUBLIC)
    HttpResponse<Me> login(HttpRequest<?> request, @Body Credentials in) {
        String name = in.name() == null ? "" : in.name().strip();
        if (name.length() > 40) throw new InputException("The name or the password is wrong.");
        limit.start(name);
        if (!Passwords.matches(in.password(), users.password(name))) throw limit.failed(name, "The name or the password is wrong.");
        limit.clear(name);
        User user = users.find(name).orElseThrow(() -> new InputException("The name or the password is wrong."));
        return sessions.start(request, user, HttpResponse.ok(Me.of(user)));
    }

    /** A new password for an existing user, with the code of the file. */
    @Post("/reset")
    @Access(Access.Level.PUBLIC)
    HttpResponse<Me> reset(HttpRequest<?> request, @Body Credentials in) {
        fileCode.check(in.code());
        User user = users.find(in.name() == null ? "" : in.name().strip()).orElseThrow(() -> new InputException(
                "There is no user with this name. The users are: " + String.join(", ", users.all().stream().map(User::name).toList()) + "."));
        users.setPassword(user.id(), Passwords.hash(Passwords.checked(in.password())));
        fileCode.used();
        endAll(user);
        return sessions.start(request, user, HttpResponse.ok(Me.of(user)));
    }

    /** Also without a valid session: the browser must forget the cookie. */
    @Post("/logout")
    @Access(Access.Level.PUBLIC)
    HttpResponse<?> logout(HttpRequest<?> request) {
        return sessions.end(request, HttpResponse.noContent());
    }

    @Post("/logout-others")
    @Access(Access.Level.USER)
    @Status(HttpStatus.NO_CONTENT)
    void logoutOthers(HttpRequest<?> request) {
        invites.cancelDevices(User.of(request).id());
        sessions.endOthers(request, User.of(request).id());
    }

    @Put("/password")
    @Access(Access.Level.USER)
    @Status(HttpStatus.NO_CONTENT)
    void password(HttpRequest<?> request, @Body NewPassword in) {
        User user = User.of(request);
        String password = Passwords.checked(in.password());
        limit.start(user.name());
        if (!Passwords.matches(in.current(), users.password(user.name()))) throw limit.failed(user.name(), "The current password is wrong.");
        users.setPassword(user.id(), Passwords.hash(password));
        invites.cancelDevices(user.id());
        sessions.endOthers(request, user.id());
    }

    private void endAll(User user) {
        invites.cancelDevices(user.id());
        sessions.endAll(user.id());
    }

    /** The device that scanned a QR code. For another device of the same person, this answer signs it in. Otherwise, its secret replaces the token, which does not work a second time. */
    @Post("/join/scan")
    @Access(Access.Level.PUBLIC)
    HttpResponse<Join> scan(HttpRequest<?> request, @Body Token in) {
        Invites.Scan scan = invites.scan(in.token(), in.device());
        User user = scan.progress().kind() == Invites.Kind.DEVICE ? invites.take(scan.claim()) : null;
        if (user != null) return sessions.startLocked(request, user, HttpResponse.ok(Join.of(null, scan.progress())));
        return HttpResponse.ok(Join.of(scan.claim(), scan.progress()));
    }

    @Post("/join/complete")
    @Access(Access.Level.PUBLIC)
    HttpResponse<Join> complete(HttpRequest<?> request, @Body Claim in) {
        invites.complete(in.claim(), in.name(), in.password());
        return joined(request, in);
    }

    /** The device asks again and again until the state is DONE. This answer signs it in. */
    @Post("/join/state")
    @Access(Access.Level.PUBLIC)
    HttpResponse<Join> joined(HttpRequest<?> request, @Body Claim in) {
        Invites.Progress progress = invites.claimed(in.claim());
        User user = invites.take(in.claim());
        HttpResponse<Join> response = HttpResponse.ok(Join.of(null, progress));
        if (user == null) return response;
        // An old password must not stay in use.
        if (progress.kind() == Invites.Kind.NEW_PASSWORD) endAll(user);
        return sessions.start(request, user, (io.micronaut.http.MutableHttpResponse<Join>) response);
    }
}
