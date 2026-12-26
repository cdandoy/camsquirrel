package camsquirrel.recording;

import camsquirrel.InputException;
import camsquirrel.recognition.RecognitionState;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

import java.util.Set;

@Controller("/api/settings/uploads")
@ExecuteOn(TaskExecutors.BLOCKING)
class UploadRulesController {
    private static final Set<Integer> SECONDS = Set.of(2, 5, 10, 30, 60);

    @Serdeable
    record Input(boolean video, boolean photos, int photoSeconds, boolean onlyPeople) {
    }

    /** {@code recognitionOff}: everything is uploaded. {@code recognitionError}: the reason, or the error of the last picture. */
    @Serdeable
    record View(boolean video, boolean photos, int photoSeconds, boolean onlyPeople, boolean recognitionOff, @Nullable String recognitionError) {
    }

    private final UploadRules rules;
    private final RecognitionState recognition;

    UploadRulesController(UploadRules rules, RecognitionState recognition) {
        this.rules = rules;
        this.recognition = recognition;
    }

    @Get
    View get() {
        UploadRules.Rules r = rules.get();
        return new View(r.video(), r.photos(), r.photoSeconds(), r.onlyPeople(), recognition.isOff(), recognition.error());
    }

    @Put
    View set(@Body Input in) {
        if (!SECONDS.contains(in.photoSeconds())) throw new InputException("Choose one of the intervals.");
        rules.set(new UploadRules.Rules(in.video(), in.photos(), in.photoSeconds(), in.onlyPeople()));
        return get();
    }
}
