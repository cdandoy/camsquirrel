package camsquirrel.motion;

import camsquirrel.Database;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;

import static camsquirrel.motion.MotionDetector.HEIGHT;
import static camsquirrel.motion.MotionDetector.WIDTH;
import static org.junit.jupiter.api.Assertions.*;

class MotionTest {
    private final Random random = new Random(1);

    /** A grey picture with noise, and a white square of {@code size} pixels at x. */
    private byte[] picture(int grey, int x, int size) {
        byte[] p = new byte[WIDTH * HEIGHT];
        for (int i = 0; i < p.length; i++) p[i] = (byte) (grey + random.nextInt(-8, 9));
        for (int y = 40; y < 40 + size; y++) {
            for (int i = x; i < x + size; i++) p[y * WIDTH + i] = (byte) 230;
        }
        return p;
    }

    private MotionDetector ready(Sensitivity sensitivity) {
        MotionDetector detector = new MotionDetector(sensitivity);
        for (int i = 0; i < 30; i++) assertFalse(detector.accept(picture(80, 0, 0)));
        return detector;
    }

    @Test
    void seesAMovingObjectInTwoPictures() {
        MotionDetector detector = ready(Sensitivity.MEDIUM);
        assertFalse(detector.accept(picture(80, 100, 40)));
        assertTrue(detector.accept(picture(80, 108, 40)));
    }

    @Test
    void theSizeDependsOnTheSensitivity() {
        for (Sensitivity s : List.of(Sensitivity.LOW, Sensitivity.MEDIUM, Sensitivity.HIGH)) {
            MotionDetector detector = ready(s);
            detector.accept(picture(80, 104, 16)); // 2 x 2 cells
            assertEquals(s == Sensitivity.HIGH, detector.accept(picture(80, 104, 16)), s.name());
        }
    }

    private static Zone rectangle(double left, double top, double right, double bottom) {
        return new Zone(List.of(new Zone.Point(left, top), new Zone.Point(right, top), new Zone.Point(right, bottom), new Zone.Point(left, bottom)));
    }

    /** Two pictures with a square of 5 x 5 cells at x = 100 to 140, y = 40 to 80. */
    private boolean sees(Sensitivity sensitivity, Zone... zones) {
        MotionDetector detector = ready(sensitivity);
        detector.setZones(List.of(zones));
        detector.accept(picture(80, 100, 40));
        return detector.accept(picture(80, 100, 40));
    }

    @Test
    void onlyMotionInAZoneCounts() {
        Zone left = rectangle(0, 0, 0.25, 1), around = rectangle(0.25, 0.1, 0.5, 0.6), right = rectangle(0.6, 0, 1, 1);
        assertTrue(sees(Sensitivity.MEDIUM));
        assertTrue(sees(Sensitivity.MEDIUM, around));
        assertTrue(sees(Sensitivity.MEDIUM, left, around));
        assertFalse(sees(Sensitivity.HIGH, left, right));
        // A triangle whose box contains the square, but not its surface.
        assertFalse(sees(Sensitivity.HIGH, new Zone(List.of(new Zone.Point(0, 1), new Zone.Point(1, 1), new Zone.Point(1, 0)))));
        // Only one column of the square is inside.
        assertFalse(sees(Sensitivity.MEDIUM, rectangle(0.43, 0, 1, 1)));
    }

    @Test
    void aSmallZoneWorksWithEachSensitivity() {
        for (Sensitivity s : List.of(Sensitivity.LOW, Sensitivity.MEDIUM, Sensitivity.HIGH)) {
            assertTrue(sees(s, rectangle(0.35, 0.3, 0.4, 0.4)), s.name());
            assertTrue(sees(s, rectangle(0.36, 0.25, 0.365, 0.45)), "thin, " + s);
        }
    }

    @Test
    void aChangeOfTheLightDoesNotCountInAZone() {
        MotionDetector detector = ready(Sensitivity.HIGH);
        detector.setZones(List.of(rectangle(0.2, 0.2, 0.4, 0.4)));
        for (int i = 0; i < 30; i++) assertFalse(detector.accept(picture(160, 0, 0)));
    }

    @Test
    void ignoresTheClockInThePicture() {
        MotionDetector detector = ready(Sensitivity.HIGH);
        for (int i = 0; i < 50; i++) assertFalse(detector.accept(picture(80, 100, i % 2 * 9)));
    }

    @Test
    void ignoresAChangeOfTheLight() {
        MotionDetector detector = ready(Sensitivity.HIGH);
        for (int i = 0; i < 30; i++) assertFalse(detector.accept(picture(160, 0, 0)));
        detector.accept(picture(160, 100, 40));
        assertTrue(detector.accept(picture(160, 100, 40)));
    }

    @Test
    void anObjectThatStaysBecomesTheBackground() {
        MotionDetector detector = ready(Sensitivity.MEDIUM);
        boolean motion = true;
        for (int i = 0; i < 5 * 90; i++) motion = detector.accept(picture(80, 100, 40));
        assertFalse(motion);
    }

    @Test
    void makesOneEventOfMotionsThatAreClose(@TempDir Path dir) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + dir.resolve("test.db"));
        try (HikariDataSource dataSource = new HikariDataSource(config)) {
            Flyway.configure().dataSource(dataSource).load().migrate();
            MotionEvents events = new MotionEvents(new Database(dataSource));
            TestClock clock = new TestClock();
            long start = clock.now;
            MotionWatch watch = new MotionWatch("door", Sensitivity.MEDIUM, events, clock);
            assertFalse(watch.covered(start, start));
            play(watch, clock, 10, false);
            play(watch, clock, 3, true);
            play(watch, clock, 5, false);
            play(watch, clock, 3, true);
            play(watch, clock, 60, false);
            assertEquals(1, events.between("door", 0, Long.MAX_VALUE, 10).size());
            MotionEvents.Event event = events.between(null, 0, Long.MAX_VALUE, 10).getFirst();
            assertTrue(event.endedAt() - event.startedAt() >= 9_000, event.toString());
            play(watch, clock, 3, true);
            assertEquals(2, events.between("door", 0, Long.MAX_VALUE, 10).size());

            assertTrue(watch.covered(start + 5_000, clock.now - 1_000));
            assertFalse(watch.covered(start, clock.now - 1_000), "the detection was still learning");
            long pause = clock.now;
            clock.now += 20_000;
            play(watch, clock, 2, false);
            assertFalse(watch.covered(pause - 5_000, clock.now - 1_000), "no pictures for 20 s");
        }
    }

    private int step;

    private void play(MotionWatch watch, TestClock clock, int seconds, boolean moving) {
        for (int i = 0; i < seconds * 5; i++) {
            clock.now += 200;
            watch.accept(moving ? picture(80, step++ * 24 % 240, 48) : picture(80, 0, 0));
        }
    }

    private static final class TestClock extends Clock {
        long now = 1_800_000_000_000L;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now);
        }
    }
}
