package camsquirrel.recording;

import io.micronaut.context.annotation.ConfigurationProperties;

import java.time.Duration;

/** {@code fullRetention}: how long a camera that keeps only motion also keeps the rest, on the local disk only. */
@ConfigurationProperties("camsquirrel.recording")
public record RecordingConfig(Duration segmentDuration, Duration fullRetention, Duration localRetention, Duration remoteRetention) {
}
