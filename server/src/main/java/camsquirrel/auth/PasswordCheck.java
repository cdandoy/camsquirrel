package camsquirrel.auth;

import jakarta.inject.Singleton;

/** Asks a signed-in user for the password again, before something that must not happen on a forgotten open browser. */
@Singleton
class PasswordCheck {
    private final UserRepository users;
    private final LoginLimit limit;

    PasswordCheck(UserRepository users, LoginLimit limit) {
        this.users = users;
        this.limit = limit;
    }

    void require(User user, String password) {
        limit.start(user.name());
        if (!Passwords.matches(password, users.password(user.name()))) throw limit.failed(user.name(), "The password is wrong.");
        limit.clear(user.name());
    }
}
