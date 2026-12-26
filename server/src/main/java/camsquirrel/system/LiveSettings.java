package camsquirrel.system;

import camsquirrel.Database;
import camsquirrel.InputException;
import camsquirrel.auth.Access;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

/** The settings of the live view, the same for all users. */
@Controller("/api/settings/live")
@ExecuteOn(TaskExecutors.BLOCKING)
class LiveSettings {
    private static final String NAME_POSITION = "live-name-position";

    enum Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    /** {@code namePosition}: of the camera names over the pictures. Many cameras write the time into a corner of their picture. */
    @Serdeable
    record View(@Nullable Corner namePosition) {
    }

    private final Database database;

    LiveSettings(Database database) {
        this.database = database;
    }

    @Get
    @Access(Access.Level.USER)
    View get() {
        return new View(database.query(rs -> Corner.valueOf(rs.getString(1)), "SELECT value FROM setting WHERE name = ?", NAME_POSITION)
                .stream().findFirst().orElse(Corner.TOP_LEFT));
    }

    @Put
    View set(@Body View view) {
        if (view.namePosition() == null) throw new InputException("Choose a corner.");
        database.update("INSERT INTO setting (name, value) VALUES (?, ?) ON CONFLICT (name) DO UPDATE SET value = excluded.value",
                NAME_POSITION, view.namePosition().name());
        return view;
    }
}
