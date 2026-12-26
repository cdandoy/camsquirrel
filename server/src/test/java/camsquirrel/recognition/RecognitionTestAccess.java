package camsquirrel.recognition;

import camsquirrel.Database;
import camsquirrel.motion.PhotoService;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;

/** Runs the recognition with another detector, for the tests of the other packages. */
public final class RecognitionTestAccess {
    public interface Detector {
        Set<Thing> detect(Path picture) throws IOException;
    }

    public static void turnOff(RecognitionState state) {
        state.off("There is no model.");
    }

    public static void analyze(PhotoService photos, Database database, Detector detector) throws InterruptedException {
        new RecognitionService(photos, new RecognitionSettings(database), new RecognitionState(), detector::detect).analyze();
    }
}
