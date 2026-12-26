package camsquirrel.motion;

import camsquirrel.auth.Access;
import camsquirrel.auth.User;
import camsquirrel.recording.PhotoUploads;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

@Controller("/api")
@ExecuteOn(TaskExecutors.BLOCKING)
class MotionController {
    private static final int LIMIT = 1000;
    private final MotionEvents events;
    private final PhotoService photos;
    private final PhotoUploads uploads;

    MotionController(MotionEvents events, PhotoService photos, PhotoUploads uploads) {
        this.uploads = uploads;
        this.photos = photos;
        this.events = events;
    }

    /** {@code from} and {@code to} are epoch milliseconds. Newest first, at most 1000. */
    @Get("/events")
    @Access(Access.Level.USER)
    List<MotionEvents.Event> list(HttpRequest<?> request, @QueryValue @Nullable String camera, @QueryValue long from, @QueryValue long to) {
        User user = User.of(request);
        if (camera != null) user.requireCamera(camera);
        if (camera != null || user.admin() || user.allCameras()) return events.between(camera, from, to, LIMIT);
        return user.cameras().stream().flatMap(c -> events.between(c, from, to, LIMIT).stream())
                .sorted(Comparator.comparingLong(MotionEvents.Event::startedAt).reversed()).limit(LIMIT).toList();
    }

    @Get("/photos/{id}.jpg")
    @Produces("image/jpeg")
    @Access(Access.Level.USER)
    HttpResponse<byte[]> photo(HttpRequest<?> request, long id) throws IOException {
        PhotoService.Photo photo = photos.find(id, User.of(request)::canSee).orElse(null);
        if (photo == null) return HttpResponse.notFound();
        Path file = photos.file(photo);
        if (!Files.exists(file) && !uploads.fetch(id, file)) return HttpResponse.notFound();
        return HttpResponse.ok(Files.readAllBytes(file)).header(HttpHeaders.CACHE_CONTROL, "private, max-age=86400, immutable")
                .header(HttpHeaders.VARY, "Cookie"); // Another user of the same browser must ask again.
    }
}
