package camsquirrel.recording;

/** Tells what to keep of the recordings of a camera. */
public interface RecordingFilter {
    boolean onlyMotion(String cameraId);

    boolean recordsSound(String cameraId);

    /** There was a motion in this period, as far as it is known now. */
    boolean hasMotion(String cameraId, long from, long to);

    /** Call this only when {@link #marginMs()} has passed since the end of the segment. */
    boolean keep(Segment segment);

    /** How much video to keep before and after a motion. */
    long marginMs();
}
