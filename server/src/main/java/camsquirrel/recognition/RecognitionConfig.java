package camsquirrel.recognition;

import io.micronaut.context.annotation.ConfigurationProperties;
import org.jspecify.annotations.Nullable;

/** {@code model}: a YOLOX file in the ONNX format. Without it, nothing is recognized. {@code minScore}: from 0 to 1. */
@ConfigurationProperties("camsquirrel.recognition")
public record RecognitionConfig(@Nullable String model, float minScore) {
}
