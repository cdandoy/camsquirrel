package camsquirrel.motion;

import camsquirrel.Database;
import camsquirrel.InputException;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The zones of each camera. They are not part of the {@link camsquirrel.camera.Camera}: a change of its other settings
 * cannot lose them, and a change of the zones does not interrupt the camera.
 */
@Singleton
public class MotionZones {
    private static final int MAX_ZONES = 20;
    private static final int MAX_POINTS = 100;
    private static final Argument<List<Zone>> TYPE = Argument.listOf(Zone.class);

    private final Database database;
    private final ObjectMapper json;

    MotionZones(Database database, ObjectMapper json) {
        this.database = database;
        this.json = json;
    }

    /** By the id of the camera. A camera without zones is missing: its whole picture counts. */
    public Map<String, List<Zone>> all() {
        Map<String, List<Zone>> zones = new HashMap<>();
        database.query(rs -> zones.put(rs.getString(1), parse(rs.getString(2))), "SELECT id, motion_zones FROM camera WHERE motion_zones IS NOT NULL");
        return zones;
    }

    public List<Zone> of(String cameraId) {
        return all().getOrDefault(cameraId, List.of());
    }

    /** An empty list: the whole picture. */
    public void set(String cameraId, @Nullable List<Zone> zones) {
        check(zones);
        try {
            database.update("UPDATE camera SET motion_zones = ? WHERE id = ?", zones == null || zones.isEmpty() ? null : json.writeValueAsString(zones), cameraId);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void check(@Nullable List<Zone> zones) {
        if (zones == null) return;
        if (zones.size() > MAX_ZONES) throw new InputException("A camera can have at most " + MAX_ZONES + " zones.");
        for (Zone zone : zones) {
            List<Zone.Point> points = zone.points();
            if (points == null || points.size() < 3) throw new InputException("A zone needs at least 3 corners.");
            if (points.size() > MAX_POINTS) throw new InputException("A zone can have at most " + MAX_POINTS + " corners.");
            // Also refuses NaN.
            if (!points.stream().allMatch(p -> p.x() >= 0 && p.x() <= 1 && p.y() >= 0 && p.y() <= 1)) throw new InputException("A zone must be inside the picture.");
            if (MotionDetector.cells(List.of(zone)) == null) throw new InputException("One of the zones is too small.");
        }
    }

    private List<Zone> parse(String text) {
        try {
            return json.readValue(text, TYPE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
