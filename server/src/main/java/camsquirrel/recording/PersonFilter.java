package camsquirrel.recording;

import camsquirrel.Database;
import camsquirrel.recognition.RecognitionState;
import camsquirrel.store.RemoteStore;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** For the rule "only when a person is detected". If the recognition cannot tell, the footage is uploaded. */
@Singleton
public class PersonFilter {
    /** After this pause, a motion cannot go on: longer than that of the motion detection. */
    private static final long ENDED_MS = 15_000;
    private static final long DETECTION_DELAY_MS = 5_000;
    /** Without a result after this time, the recognition does not work. */
    static final long PATIENCE_MS = Duration.ofHours(1).toMillis();

    /** {@code UNKNOWN}: the recognition did not work for it. {@code OPEN}: the motion goes on, or is not analyzed yet. */
    enum Result { PERSON, NOBODY, UNKNOWN, OPEN }

    record Motion(long from, long to, Result result) {
    }

    private final Database database;
    private final SegmentRepository segments;
    private final RecordingFilter filter;
    private final RecognitionState recognition;
    private final RemoteStore remote;
    private final Clock clock;

    @Inject
    PersonFilter(Database database, SegmentRepository segments, RecordingFilter filter, RecognitionState recognition, RemoteStore remote) {
        this(database, segments, filter, recognition, remote, Clock.systemUTC());
    }

    PersonFilter(Database database, SegmentRepository segments, RecordingFilter filter, RecognitionState recognition, RemoteStore remote, Clock clock) {
        this.database = database;
        this.segments = segments;
        this.filter = filter;
        this.recognition = recognition;
        this.remote = remote;
        this.clock = clock;
    }

    private List<Motion> motions(String where, Object... args) {
        return database.query(rs -> {
            long to = rs.getLong("ended_at");
            Result result;
            if (rs.getBoolean("person")) result = Result.PERSON;
            else if (recognition.isOff() || rs.getBoolean("unseen")) result = Result.UNKNOWN;
            else if (clock.millis() < to + ENDED_MS) result = Result.OPEN;
            else if (rs.getLong("next_photo_at") <= to || rs.getLong("next_sample_at") <= to || rs.getBoolean("waiting")) {
                result = clock.millis() < to + PATIENCE_MS ? Result.OPEN : Result.UNKNOWN;
            } else result = rs.getBoolean("photos") ? Result.NOBODY : Result.UNKNOWN;
            return new Motion(rs.getLong("started_at"), to, result);
        }, """
                SELECT e.*, EXISTS (SELECT 1 FROM photo WHERE event_id = e.id) AS photos,
                       EXISTS (SELECT 1 FROM photo WHERE event_id = e.id AND objects IS NULL) AS waiting,
                       EXISTS (SELECT 1 FROM photo WHERE event_id = e.id AND objects LIKE '%PERSON%') AS person
                FROM motion_event e
                """ + where, args);
    }

    /** NOBODY if the motion is gone. */
    Result of(long eventId) {
        return motions("WHERE id = ?", eventId).stream().map(Motion::result).findFirst().orElse(Result.NOBODY);
    }

    /** Decides the recordings that wait: those of a motion with a person, and near it, are uploaded. */
    @Scheduled(fixedDelay = "2s", initialDelay = "10s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    void decide() {
        Map<String, List<Segment>> waiting = segments.waitForPerson().stream().collect(Collectors.groupingBy(Segment::cameraId));
        waiting.forEach((camera, list) -> {
            long first = list.getFirst().startedAt() - filter.marginMs();
            long last = list.stream().mapToLong(s -> s.startedAt() + s.durationMs()).max().orElseThrow() + filter.marginMs();
            List<Motion> motions = motions("WHERE camera_id = ? AND started_at < ? AND ended_at > ?", camera, last, first);
            for (Segment s : list) {
                Result result = decide(s, motions);
                if (result != Result.OPEN) segments.decided(s.id(), result != Result.NOBODY, remote.uploads());
            }
        });
    }

    private Result decide(Segment s, List<Motion> all) {
        long from = s.startedAt() - filter.marginMs();
        long to = s.startedAt() + s.durationMs() + filter.marginMs();
        List<Result> near = all.stream().filter(m -> m.from() < to && m.to() > from).map(Motion::result).toList();
        if (near.contains(Result.PERSON)) return Result.PERSON;
        if (near.contains(Result.UNKNOWN)) return Result.UNKNOWN;
        if (near.contains(Result.OPEN) || clock.millis() < to + DETECTION_DELAY_MS) return Result.OPEN;
        // Without the motion detection, nobody has looked for a person.
        return near.isEmpty() && filter.keep(s) ? Result.UNKNOWN : Result.NOBODY;
    }
}
