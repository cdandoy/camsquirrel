package camsquirrel;

import camsquirrel.auth.Access;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/** Serves the web page in the installed application. In development, Vite does this. */
@Controller
@Requires(property = "camsquirrel.page")
@ExecuteOn(TaskExecutors.BLOCKING)
class PageController {
    /** No "..", no backslash and no colon: the file is always in the folder. */
    private static final Pattern FILE = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9._-]*(/[A-Za-z0-9_-][A-Za-z0-9._-]*)*");

    private final Path folder;

    PageController(@Value("${camsquirrel.page}") String folder) {
        this.folder = Path.of(folder).toAbsolutePath();
    }

    @Get
    @Access(Access.Level.PUBLIC)
    HttpResponse<?> start() throws IOException {
        return page();
    }

    @Get("/{+path}")
    @Access(Access.Level.PUBLIC)
    HttpResponse<?> file(String path) throws IOException {
        if (path.matches("(?i)/*(api|internal)(/.*)?")) return HttpResponse.notFound();
        if (FILE.matcher(path).matches()) {
            Path file = folder.resolve(path);
            if (Files.isRegularFile(file)) {
                // The name of an asset contains a hash of its content.
                return send(file, path.startsWith("assets/") ? "public, max-age=31536000, immutable" : "no-cache");
            }
        }
        // An address of the router of the page, such as /settings/remote.
        return path.substring(path.lastIndexOf('/') + 1).contains(".") ? HttpResponse.notFound() : page();
    }

    private HttpResponse<?> page() throws IOException {
        return send(folder.resolve("index.html"), "no-cache");
    }

    private static HttpResponse<?> send(Path file, String cache) throws IOException {
        MediaType type = MediaType.forExtension(file.toString().substring(file.toString().lastIndexOf('.') + 1)).orElse(MediaType.APPLICATION_OCTET_STREAM_TYPE);
        return HttpResponse.ok(Files.readAllBytes(file)).contentType(type).header(HttpHeaders.CACHE_CONTROL, cache)
                .header("X-Content-Type-Options", "nosniff");
    }
}
