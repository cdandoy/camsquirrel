package camsquirrel.desktop;

import camsquirrel.auth.Access;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import io.micronaut.context.event.ShutdownEvent;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.annotation.Post;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.runtime.server.event.ServerStartupEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.UUID;

/** Lets the launcher and the installer stop the application without a loss of the running recordings. */
@Controller
@Requires(property = "camsquirrel.page")
class DesktopController {
    private final Path file;
    private final String token = UUID.randomUUID().toString();

    DesktopController(@Value("${camsquirrel.data-dir}") String dataDir) {
        this.file = Path.of(dataDir).toAbsolutePath().resolve(Desktop.CONTROL);
    }

    @EventListener
    void started(ServerStartupEvent event) throws IOException {
        Files.writeString(file, ProcessHandle.current().pid() + " " + event.getSource().getPort() + " " + token);
    }

    @EventListener
    void stopped(ShutdownEvent event) throws IOException {
        Files.deleteIfExists(file);
    }

    /** Only from this computer, see AuthFilter. */
    @Post(Desktop.STOP)
    @Access(Access.Level.PUBLIC)
    HttpResponse<?> stop(@Header("X-Stop-Token") String given) {
        if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) return HttpResponse.unauthorized();
        Thread.ofPlatform().start(() -> {
            try {
                Thread.sleep(300); // For the answer.
            } catch (InterruptedException e) {
                // Stop now.
            }
            System.exit(0);
        });
        return HttpResponse.noContent();
    }
}
