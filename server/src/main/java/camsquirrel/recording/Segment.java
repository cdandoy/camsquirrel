package camsquirrel.recording;

import org.jspecify.annotations.Nullable;

/**
 * One recorded file of a camera. {@code local} and {@code remote} tell where a complete copy exists.
 *
 * @param remoteKey   the encrypted object, or null if there is none, or if it is an older one without encryption
 * @param lockedUntil nobody can delete the remote copy before this time; 0 without a lock
 */
public record Segment(long id, String cameraId, String relPath, long startedAt, long durationMs,
                      long initSize, long size, int pcmTrack, boolean local, boolean remote,
                      @Nullable String remoteKey, long lockedUntil) {
    boolean hasSound() {
        return pcmTrack != Fmp4Info.NO_SOUND;
    }
}
