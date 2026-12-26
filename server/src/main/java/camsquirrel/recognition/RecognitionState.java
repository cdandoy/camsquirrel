package camsquirrel.recognition;

import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

/** Tells the rest of the server if the recognition works. */
@Singleton
public class RecognitionState {
    private volatile boolean off;
    private volatile @Nullable String error;

    /** It cannot work until the next start. */
    public boolean isOff() {
        return off;
    }

    /** Why it does not work, or why the last picture failed. Null if all is well. */
    public @Nullable String error() {
        return error;
    }

    void off(String reason) {
        error = reason;
        off = true;
    }

    void result(@Nullable String failure) {
        if (!off) error = failure;
    }
}
