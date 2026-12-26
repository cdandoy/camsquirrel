package camsquirrel.motion;

import io.micronaut.context.annotation.ConfigurationProperties;

import java.time.Duration;

/** {@code margin}: how much video to keep before and after a motion. */
@ConfigurationProperties("camsquirrel.motion")
public record MotionConfig(String ffmpeg, Duration margin, Duration photoInterval) {
}
