package camsquirrel.recording;

import java.io.IOException;
import java.nio.file.Path;

/** Replaces a recording with one that has the same video. After an error, the file is unchanged. */
interface SoundEditor {
    void removeSound(Path file) throws IOException;

    /** For raw PCM sound, which browsers refuse. FLAC loses nothing and is smaller. */
    void toFlac(Path file) throws IOException;
}
