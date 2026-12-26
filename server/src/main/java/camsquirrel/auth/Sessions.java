package camsquirrel.auth;

import camsquirrel.Database;
import camsquirrel.media.LiveSessions;
import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.cookie.Cookie;
import io.micronaut.http.cookie.SameSite;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Optional;

/** The logins of the browsers. A session ends 90 days after its last use. */
@Singleton
class Sessions {
    /** After the password, an administrator can change the settings during this time. More use does not extend it. */
    static final Duration UNLOCKED = Duration.ofMinutes(60);
    private static final long IDLE_MS = Duration.ofDays(90).toMillis();
    private static final long HOUR_MS = Duration.ofHours(1).toMillis();

    private final Database database;
    private final LiveSessions live;
    private final String cookieName;

    /** Browsers do not separate cookies by port: two servers on one computer need different names. */
    Sessions(Database database, LiveSessions live, @Value("${camsquirrel.session-cookie:camsquirrel}") String cookieName) {
        this.database = database;
        this.live = live;
        this.cookieName = cookieName;
    }

    /** The database is read for each request: a changed permission applies at once. */
    Optional<User> user(HttpRequest<?> request) {
        String hash = hash(request);
        if (hash == null) return Optional.empty();
        long now = System.currentTimeMillis();
        Optional<User> user = database.query(UserRepository.ROW, UserRepository.SELECT + """
                JOIN session s ON s.user_id = u.id WHERE s.token_hash = ? AND s.used_at > ?
                """, hash, now - IDLE_MS).stream().findFirst();
        if (user.isPresent()) database.update("UPDATE session SET used_at = ? WHERE token_hash = ? AND used_at < ?", now, hash, now - HOUR_MS);
        return user;
    }

    /** The seconds until a change needs the password again. 0: it needs it now. */
    long unlockedSeconds(HttpRequest<?> request) {
        long until = database.query(rs -> rs.getLong(1), "SELECT unlocked_until FROM session WHERE token_hash = ?", String.valueOf(hash(request)))
                .stream().findFirst().orElse(0L);
        return Math.max(0, Math.ceilDiv(until - System.currentTimeMillis(), 1000L));
    }

    /** Only this browser, after a check of the password. */
    void unlock(HttpRequest<?> request) {
        setUnlockedUntil(request, System.currentTimeMillis() + UNLOCKED.toMillis());
    }

    void lock(HttpRequest<?> request) {
        setUnlockedUntil(request, 0);
    }

    private void setUnlockedUntil(HttpRequest<?> request, long time) {
        database.update("UPDATE session SET unlocked_until = ? WHERE token_hash = ?", time, String.valueOf(hash(request)));
    }

    /** The person has just entered or chosen the password: the session starts unlocked. */
    <T> MutableHttpResponse<T> start(HttpRequest<?> request, User user, MutableHttpResponse<T> response) {
        return start(request, user, response, UNLOCKED);
    }

    /** Without the password, for example with a QR code: a change needs it first. */
    <T> MutableHttpResponse<T> startLocked(HttpRequest<?> request, User user, MutableHttpResponse<T> response) {
        return start(request, user, response, Duration.ZERO);
    }

    private <T> MutableHttpResponse<T> start(HttpRequest<?> request, User user, MutableHttpResponse<T> response, Duration unlocked) {
        String token = Tokens.random();
        long now = System.currentTimeMillis();
        database.update("INSERT INTO session (token_hash, user_id, created_at, used_at, unlocked_until) VALUES (?, ?, ?, ?, ?)",
                Tokens.sha256(token), user.id(), now, now, now + unlocked.toMillis());
        // Browsers accept at most 400 days.
        return response.cookie(cookie(request, token).maxAge(Duration.ofDays(400)));
    }

    <T> MutableHttpResponse<T> end(HttpRequest<?> request, MutableHttpResponse<T> response) {
        String hash = hash(request);
        if (hash != null) database.update("DELETE FROM session WHERE token_hash = ?", hash);
        return response.cookie(cookie(request, "").maxAge(0));
    }

    void endAll(long userId) {
        database.update("DELETE FROM session WHERE user_id = ?", userId);
        live.end(userId);
    }

    void endOthers(HttpRequest<?> request, long userId) {
        database.update("DELETE FROM session WHERE user_id = ? AND token_hash <> ?", userId, String.valueOf(hash(request)));
        live.end(userId); // Also on this device: its page connects again.
    }

    @Scheduled(fixedDelay = "6h", initialDelay = "1m")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void deleteOld() {
        database.update("DELETE FROM session WHERE used_at < ?", System.currentTimeMillis() - IDLE_MS);
    }

    private @Nullable String hash(HttpRequest<?> request) {
        return request.getCookies().findCookie(cookieName).map(Cookie::getValue).filter(v -> !v.isEmpty()).map(Tokens::sha256).orElse(null);
    }

    private Cookie cookie(HttpRequest<?> request, String value) {
        return Cookie.of(cookieName, value).httpOnly(true).sameSite(SameSite.Lax).path("/").secure(Client.isSecure(request));
    }
}
