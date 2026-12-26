package camsquirrel.auth;

import camsquirrel.Database;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.List;

/** A pause after each wrong password: 1 s, 3 s, 9 s, 27 s. The fifth one locks the account, until an administrator unlocks it. */
@Singleton
class LoginLimit {
    static final int MAX = 5;

    /** {@code waitSeconds}: no attempt before this time. Null: the account is locked. */
    static final class RefusedException extends RuntimeException {
        final HttpStatus status;
        final @Nullable Long waitSeconds;

        RefusedException(HttpStatus status, String message, @Nullable Long waitSeconds) {
            super(message);
            this.status = status;
            this.waitSeconds = waitSeconds;
        }
    }

    @Serdeable
    record Refused(String message, @Nullable Long waitSeconds) {
    }

    @Singleton
    static class Handler implements ExceptionHandler<RefusedException, HttpResponse<?>> {
        @Override
        public HttpResponse<?> handle(HttpRequest request, RefusedException e) {
            return HttpResponse.status(e.status).body(new Refused(e.getMessage(), e.waitSeconds));
        }
    }

    private record Failures(int count, long nextAt) {
    }

    private final Database database;

    LoginLimit(Database database) {
        this.database = database;
    }

    @Scheduled(initialDelay = "0s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void warmUp() {
        Passwords.warmUp();
    }

    static long pauseMs(int count) {
        return 1000L * (long) Math.pow(3, Math.min(count, MAX) - 1);
    }

    /** Before the check of the password. Counts it as wrong already, so that many attempts at the same time do not avoid the pause. */
    void start(String name) {
        long now = System.currentTimeMillis();
        database.transaction(s -> {
            Failures f = s.query(rs -> new Failures(rs.getInt(1), rs.getLong(2)), "SELECT count, next_at FROM login_failure WHERE name = ?", name)
                    .stream().findFirst().orElse(new Failures(0, 0));
            if (f.count() >= MAX) throw locked();
            if (f.nextAt() > now) {
                long wait = Math.ceilDiv(f.nextAt() - now, 1000L);
                throw new RefusedException(HttpStatus.TOO_MANY_REQUESTS, "Wait before the next attempt.", wait);
            }
            s.update("""
                    INSERT INTO login_failure (name, count, next_at, last_at) VALUES (?1, ?2, ?3, ?4)
                    ON CONFLICT (name) DO UPDATE SET count = ?2, next_at = ?3, last_at = ?4
                    """, name, f.count() + 1, now + pauseMs(f.count() + 1), now);
            return null;
        });
    }

    /** The password was wrong. The pause starts now: the check itself takes time. */
    RefusedException failed(String name, String message) {
        int count = database.query(rs -> rs.getInt(1), "SELECT count FROM login_failure WHERE name = ?", name).stream().findFirst().orElse(1);
        if (count >= MAX) return locked();
        long pause = pauseMs(count);
        database.update("UPDATE login_failure SET next_at = ? WHERE name = ?", System.currentTimeMillis() + pause, name);
        int left = MAX - count;
        return new RefusedException(HttpStatus.BAD_REQUEST, message + (left == 1 ? " One attempt left." : " " + left + " attempts left."), pause / 1000);
    }

    /** After a correct password, or by an administrator. */
    void clear(String name) {
        database.update("DELETE FROM login_failure WHERE name = ?", name);
    }

    List<String> lockedNames() {
        return database.query(rs -> rs.getString(1), "SELECT u.name FROM app_user u JOIN login_failure f ON f.name = u.name WHERE f.count >= ?", MAX);
    }

    private static RefusedException locked() {
        return new RefusedException(HttpStatus.LOCKED, "This account is locked after " + MAX + " wrong passwords. An administrator can unlock it.", null);
    }

    @Scheduled(fixedDelay = "6h", initialDelay = "2m")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void deleteUnknownNames() {
        database.update("DELETE FROM login_failure WHERE last_at < ? AND NOT EXISTS (SELECT 1 FROM app_user u WHERE u.name = login_failure.name)",
                System.currentTimeMillis() - Duration.ofDays(1).toMillis());
    }
}
