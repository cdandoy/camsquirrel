package camsquirrel.desktop;

import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.server.EmbeddedServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The server without Vite. */
class InstalledTest {
    @TempDir
    Path dir;

    private EmbeddedServer start() {
        return ApplicationContext.run(EmbeddedServer.class, Map.of("camsquirrel.data-dir", dir.resolve("data").toString(), "camsquirrel.page", dir.resolve("page").toString(),
                "micronaut.server.port", -1, "camsquirrel.media.binary", "no-mediamtx", "micronaut.scheduling.enabled", false), "test");
    }

    private HttpResponse<String> send(EmbeddedServer server, String method, String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server.getURL() + path)).method(method, HttpRequest.BodyPublishers.noBody());
        if (headers.length > 0) request.headers(headers);
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void servesThePageAndProtectsTheRest() throws Exception {
        Files.createDirectories(dir.resolve("page/assets"));
        Files.writeString(dir.resolve("page/index.html"), "<p>the page</p>");
        Files.writeString(dir.resolve("page/assets/a-1.js"), "script()");
        Files.writeString(dir.resolve("secret.txt"), "secret");
        try (EmbeddedServer server = start()) {
            for (String path : List.of("/", "/settings/remote", "/cameras/hall/zones", "/?at=5")) {
                HttpResponse<String> r = send(server, "GET", path);
                assertEquals(200, r.statusCode(), path);
                assertEquals("<p>the page</p>", r.body(), path);
                assertTrue(r.headers().firstValue("Content-Type").orElseThrow().startsWith("text/html"), path);
                assertEquals("no-cache", r.headers().firstValue("Cache-Control").orElseThrow());
            }
            HttpResponse<String> script = send(server, "GET", "/assets/a-1.js");
            assertEquals("script()", script.body());
            assertTrue(script.headers().firstValue("Content-Type").orElseThrow().contains("javascript"));
            assertTrue(script.headers().firstValue("Cache-Control").orElseThrow().contains("immutable"));

            for (String path : List.of("/assets/b.js", "/../secret.txt", "/%2e%2e/secret.txt", "/..%2fsecret.txt", "/..%5csecret.txt", "/assets/%2e%2e/%2e%2e/secret.txt", "/api/nothing", "/api", "//api/nothing")) {
                HttpResponse<String> r = send(server, "GET", path);
                assertTrue(r.statusCode() >= 400, path + " " + r.statusCode());
                assertFalse(r.body().contains("secret") && !r.body().contains("message"), path + r.body());
            }
            assertEquals(200, send(server, "GET", "/api/auth/state").statusCode());
            for (String path : List.of("/api/cameras", "/api/events", "/api/system", "/api/photos/1.jpg", "/api/cameras/hall/playlist.m3u8")) {
                assertEquals(401, send(server, "GET", path).statusCode(), path);
            }
            assertEquals(401, send(server, "POST", "/settings").statusCode());
            assertEquals(401, send(server, "POST", Desktop.STOP, "X-Stop-Token", "wrong").statusCode());
            assertEquals(404, send(server, "POST", Desktop.STOP, "X-Stop-Token", "wrong", "X-Forwarded-For", "192.0.2.7").statusCode());
            assertEquals(404, send(server, "POST", "/internal/segments", "X-Forwarded-For", "192.0.2.7").statusCode());

            assertEquals("http://127.0.0.1:" + server.getPort(), Desktop.running(dir.resolve("data")).orElseThrow());
        }
        assertTrue(Desktop.running(dir.resolve("data")).isEmpty());
        assertTrue(Desktop.stop(dir.resolve("data")));
    }

    @Test
    void onlyOneServerUsesAFolder() throws Exception {
        Files.createDirectories(dir.resolve("page"));
        try (EmbeddedServer first = start()) {
            Throwable e = assertThrows(RuntimeException.class, this::start);
            while (e.getCause() != null) e = e.getCause();
            assertTrue(e.getMessage().contains("Another CamSquirrel already uses the folder"), e.getMessage());
            assertTrue(first.isRunning());
        }
        start().close();
    }
}
