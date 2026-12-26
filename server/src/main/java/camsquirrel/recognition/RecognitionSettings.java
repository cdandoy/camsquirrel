package camsquirrel.recognition;

import camsquirrel.Database;
import camsquirrel.InputException;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;

import java.util.Set;

/** How often the recognition looks at a motion. */
@Controller("/api/settings/recognition")
@ExecuteOn(TaskExecutors.BLOCKING)
class RecognitionSettings {
    private static final String INTERVAL = "recognition-interval";
    private static final int DEFAULT_SECONDS = 1;
    private static final Set<Integer> SECONDS = Set.of(0, 1, 2, 5);

    /** {@code intervalSeconds}: 0 looks only at the photos. */
    @Serdeable
    record View(int intervalSeconds) {
    }

    private final Database database;

    RecognitionSettings(Database database) {
        this.database = database;
    }

    @Get
    View get() {
        return new View(database.query(rs -> Integer.parseInt(rs.getString(1)), "SELECT value FROM setting WHERE name = ?", INTERVAL)
                .stream().findFirst().orElse(DEFAULT_SECONDS));
    }

    @Put
    View set(@Body View view) {
        if (!SECONDS.contains(view.intervalSeconds())) throw new InputException("Choose one of the intervals.");
        database.update("INSERT INTO setting (name, value) VALUES (?, ?) ON CONFLICT (name) DO UPDATE SET value = excluded.value",
                INTERVAL, String.valueOf(view.intervalSeconds()));
        return view;
    }
}
