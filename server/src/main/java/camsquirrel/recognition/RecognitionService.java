package camsquirrel.recognition;

import camsquirrel.motion.PhotoService;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Looks for people, pets and cars on the photos of the motions, and on pictures between them, newest first. Such a picture
 * becomes a photo if it shows something new. The pictures never leave this computer.
 */
@Singleton
class RecognitionService {
    private static final Logger LOG = LoggerFactory.getLogger(RecognitionService.class);
    /** For each run. So a new motion does not wait for all old ones. */
    private static final int PHOTOS = 20;
    private static final int SAMPLES = 3;

    /** Tells what a picture file shows. */
    @FunctionalInterface
    interface Detector {
        Set<Thing> detect(Path picture) throws Exception;
    }

    private final PhotoService photos;
    private final RecognitionSettings settings;
    private final RecognitionState state;
    private final @Nullable RecognitionConfig config;
    private boolean started;
    private @Nullable YoloxDetector yolox;
    private @Nullable Detector detector;

    @Inject
    RecognitionService(PhotoService photos, RecognitionSettings settings, RecognitionState state, RecognitionConfig config) {
        this.state = state;
        this.photos = photos;
        this.settings = settings;
        this.config = config;
    }

    RecognitionService(PhotoService photos, RecognitionSettings settings, RecognitionState state, Detector detector) {
        this.state = state;
        this.photos = photos;
        this.settings = settings;
        this.config = null;
        this.detector = detector;
        this.started = true;
    }

    @Scheduled(fixedDelay = "2s", initialDelay = "15s")
    @ExecuteOn(TaskExecutors.BLOCKING)
    synchronized void analyze() throws InterruptedException {
        if (!started) start();
        if (detector == null) return;
        for (PhotoService.Photo photo : photos.notAnalyzed(PHOTOS)) {
            Set<Thing> things = detect(photos.file(photo));
            if (things == null) photos.notRecognized(photo);
            else photos.analyzed(photo.id(), things);
        }
        int seconds = settings.get().intervalSeconds();
        if (seconds == 0) {
            photos.skipSamples();
            return;
        }
        for (PhotoService.Samples samples : photos.samples(seconds * 1000L, SAMPLES)) {
            try {
                Set<Thing> known = EnumSet.noneOf(Thing.class);
                known.addAll(samples.known());
                for (PhotoService.Sample sample : samples.pictures()) {
                    if (known.size() == Thing.values().length) break;
                    Set<Thing> things = detect(sample.file());
                    if (things == null) photos.unseen(samples.eventId());
                    else if (known.addAll(things)) photos.keep(samples, sample, things);
                }
            } catch (IOException e) {
                photos.unseen(samples.eventId());
                LOG.warn("Cannot keep a photo of {}: {}", samples.cameraId(), e.getMessage());
            } finally {
                photos.sampled(samples);
            }
        }
    }

    /** Null after an error: that is not the same as a picture that shows nothing. */
    private @Nullable Set<Thing> detect(Path picture) {
        try {
            Set<Thing> things = detector.detect(picture);
            state.result(null);
            return things;
        } catch (Exception e) {
            LOG.warn("Cannot analyze {}: {}", picture, e.getMessage());
            state.result("A picture could not be analyzed: " + e.getMessage());
            return null;
        }
    }

    private void start() {
        started = true;
        if (config.model() == null || !Files.exists(Path.of(config.model()))) {
            LOG.warn("People, pets and cars are not recognized: there is no model file {}", config.model());
            state.off("The recognition model is missing.");
            return;
        }
        try {
            YoloxDetector model = new YoloxDetector(Path.of(config.model()));
            yolox = model;
            detector = file -> {
                BufferedImage picture = ImageIO.read(file.toFile());
                if (picture == null) throw new IOException("not a picture");
                return model.detect(picture, config.minScore());
            };
        } catch (Exception | LinkageError e) {
            // For example a Mac with an Intel processor: ONNX Runtime has no library for it.
            LOG.warn("People, pets and cars are not recognized on this computer: {}", e.toString());
            state.off("The recognition does not work on this computer.");
        }
    }

    @PreDestroy
    synchronized void close() throws Exception {
        started = true;
        detector = null;
        if (yolox != null) yolox.close();
        yolox = null;
    }
}
