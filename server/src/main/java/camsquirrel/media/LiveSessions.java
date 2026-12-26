package camsquirrel.media;

import jakarta.inject.Singleton;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The live views that are open in MediaMTX, and who watches them. MediaMTX itself knows no users. */
@Singleton
public class LiveSessions {
    private final MediaConfig config;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    /** The user of each session, by its path in MediaMTX. A browser that disappears does not end its session here. */
    private final Map<String, Long> sessions = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > 5000;
        }
    };

    LiveSessions(MediaConfig config) {
        this.config = config;
    }

    record Answer(int status, String sdp, String path) {
    }

    Answer start(long userId, String cameraId, String offer) throws IOException, InterruptedException {
        HttpResponse<String> r = send("/" + cameraId + "/whep", "POST", HttpRequest.BodyPublishers.ofString(offer));
        String path = r.headers().firstValue("Location").map(l -> URI.create(l).getPath()).orElse("");
        if (r.statusCode() != 201 || !path.matches("/" + cameraId + "/whep/[0-9a-zA-Z-]+")) return new Answer(r.statusCode(), "", "");
        synchronized (sessions) {
            sessions.put(path, userId);
        }
        return new Answer(201, r.body(), path);
    }

    /** Ends one session of this user. */
    boolean end(long userId, String path) throws IOException, InterruptedException {
        synchronized (sessions) {
            if (!sessions.remove(path, userId)) return false;
        }
        send(path, "DELETE", HttpRequest.BodyPublishers.noBody());
        return true;
    }

    /** Ends all sessions of a user whose permissions have changed. The page connects again, if it still can. */
    public void end(long userId) {
        List<String> paths;
        synchronized (sessions) {
            paths = sessions.entrySet().stream().filter(e -> e.getValue() == userId).map(Map.Entry::getKey).toList();
        }
        for (String path : paths) {
            try {
                end(userId, path);
            } catch (IOException e) {
                // MediaMTX restarts: the session is gone.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private HttpResponse<String> send(String path, String method, HttpRequest.BodyPublisher body) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + config.webrtcPort() + path)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/sdp").method(method, body).build(), HttpResponse.BodyHandlers.ofString());
    }
}
