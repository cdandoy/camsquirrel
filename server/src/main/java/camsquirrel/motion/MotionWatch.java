package camsquirrel.motion;

import java.time.Clock;
import java.util.List;

/** Turns the pictures of one camera into events, and remembers when it could see. */
final class MotionWatch {
    /** Motion after a shorter pause belongs to the same event. */
    static final long EVENT_GAP_MS = 10_000;
    private static final long SAVE_EVERY_MS = 1_000;
    /** After a longer pause between two pictures, the detection was blind. */
    private static final long BLIND_MS = 3_000;

    private final String cameraId;
    private final MotionEvents events;
    private final Clock clock;
    private final MotionDetector detector;

    private long eventId;
    private long savedAt;
    private volatile List<Zone> zones = List.of();
    private List<Zone> usedZones = zones;
    private volatile long watchingSince;
    private volatile long lastPicture;
    private volatile long lastMotion;

    MotionWatch(String cameraId, Sensitivity sensitivity, MotionEvents events, Clock clock) {
        this.cameraId = cameraId;
        this.events = events;
        this.clock = clock;
        this.detector = new MotionDetector(sensitivity);
    }

    /** From any thread. The detection continues without a pause. */
    void setZones(List<Zone> zones) {
        this.zones = zones;
    }

    void accept(byte[] picture) {
        long now = clock.millis();
        List<Zone> wanted = zones;
        if (!wanted.equals(usedZones)) detector.setZones(usedZones = wanted);
        boolean motion = detector.accept(picture);
        if (!detector.ready() || now - lastPicture > BLIND_MS) watchingSince = now;
        lastPicture = now;
        if (!motion) return;
        if (eventId == 0 || now - lastMotion > EVENT_GAP_MS) {
            eventId = events.start(cameraId, now);
            savedAt = now;
        } else if (now - savedAt >= SAVE_EVERY_MS) {
            events.extend(eventId, now);
            savedAt = now;
        }
        lastMotion = now;
    }

    /** True if the detection saw the whole period. */
    boolean covered(long from, long to) {
        return watchingSince != 0 && watchingSince <= from && lastPicture >= to;
    }

    boolean seesPictures() {
        return detector.ready() && clock.millis() - lastPicture < BLIND_MS;
    }

    /** Longer than the 3 s between two updates of the web page. */
    boolean moving() {
        return clock.millis() - lastMotion < 4_000;
    }
}
