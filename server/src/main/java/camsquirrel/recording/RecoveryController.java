package camsquirrel.recording;

import camsquirrel.Database;
import camsquirrel.store.VideoKeys;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

/** The recovery code of the remote recordings, and their restore on another installation. For administrators. */
@Controller("/api/recovery")
@ExecuteOn(TaskExecutors.BLOCKING)
class RecoveryController {
    private static final String SAVED = "recovery-code-saved";

    @Serdeable
    record Code(String code) {
        @Override
        public String toString() {
            return "Code";
        }
    }

    /** The current one first. The others are of recordings from before a restore. */
    @Serdeable
    record Codes(List<String> codes) {
        @Override
        public String toString() {
            return "Codes";
        }
    }

    /** {@code saved}: the user has copied the present code. */
    @Serdeable
    record View(boolean saved, RestoreService.State restore) {
    }

    private final VideoKeys keys;
    private final RestoreService restore;
    private final Database database;

    RecoveryController(VideoKeys keys, RestoreService restore, Database database) {
        this.keys = keys;
        this.restore = restore;
        this.database = database;
    }

    @Get
    View get() {
        boolean saved = database.query(rs -> rs.getString(1), "SELECT value FROM setting WHERE name = ?", SAVED).contains(keys.current().id());
        return new View(saved, restore.state());
    }

    /** Not a GET, so that it needs an unlocked session, see {@link camsquirrel.auth.Access}. */
    @Post("/code")
    HttpResponse<Codes> code() {
        return HttpResponse.ok(new Codes(keys.all().stream().map(VideoKeys.Key::code).toList())).header(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    @Post("/saved")
    View saved() {
        database.update("INSERT INTO setting (name, value) VALUES (?, ?) ON CONFLICT (name) DO UPDATE SET value = excluded.value", SAVED, keys.current().id());
        return get();
    }

    @Post("/restore")
    View restore(@Body Code in) {
        restore.start(in.code());
        return get();
    }
}
