package camsquirrel.media;

import camsquirrel.auth.Access;
import camsquirrel.auth.User;
import camsquirrel.camera.CameraRepository;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;

import java.io.IOException;

/** Starts and ends a live view (WebRTC, WHEP). The video then goes from MediaMTX to the browser directly. */
@Controller("/api/live")
@ExecuteOn(TaskExecutors.BLOCKING)
class LiveController {
    private final LiveSessions sessions;
    private final CameraRepository cameras;

    LiveController(LiveSessions sessions, CameraRepository cameras) {
        this.sessions = sessions;
        this.cameras = cameras;
    }

    @Post("/{cameraId}/whep")
    @Consumes("application/sdp")
    @Produces("application/sdp")
    @Access(Access.Level.USER)
    HttpResponse<String> start(HttpRequest<?> request, String cameraId, @Body String offer) throws InterruptedException {
        User user = User.of(request);
        user.requireCamera(cameraId);
        if (cameras.find(cameraId).isEmpty()) return HttpResponse.notFound();
        try {
            LiveSessions.Answer answer = sessions.start(user.id(), cameraId, offer);
            if (answer.status() != 201) return HttpResponse.status(answer.status() == 404 ? HttpStatus.NOT_FOUND : HttpStatus.BAD_GATEWAY);
            return HttpResponse.<String>status(HttpStatus.CREATED).body(answer.sdp()).header("Location", "/api/live" + answer.path());
        } catch (IOException e) {
            return HttpResponse.status(HttpStatus.BAD_GATEWAY);
        }
    }

    @Delete("/{cameraId}/whep/{session}")
    @Access(Access.Level.USER)
    HttpResponse<?> end(HttpRequest<?> request, String cameraId, String session) throws IOException, InterruptedException {
        return sessions.end(User.of(request).id(), "/" + cameraId + "/whep/" + session) ? HttpResponse.noContent() : HttpResponse.notFound();
    }
}
