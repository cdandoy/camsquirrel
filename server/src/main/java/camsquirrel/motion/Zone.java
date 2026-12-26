package camsquirrel.motion;

import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

/** A polygon in the picture where motion counts. The coordinates go from 0 (left, top) to 1 (right, bottom). */
@Serdeable
public record Zone(List<Point> points) {
    @Serdeable
    public record Point(double x, double y) {
    }

    boolean contains(double x, double y) {
        boolean inside = false;
        for (int i = 0, j = points.size() - 1; i < points.size(); j = i++) {
            Point a = points.get(i), b = points.get(j);
            if (a.y > y != b.y > y && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x) inside = !inside;
        }
        return inside;
    }
}
