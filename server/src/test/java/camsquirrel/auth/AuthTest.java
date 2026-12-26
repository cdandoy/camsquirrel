package camsquirrel.auth;

import camsquirrel.Database;
import io.micronaut.context.ApplicationContext;
import io.micronaut.json.JsonMapper;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.web.router.Router;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** The whole server over HTTP, with its own data folder and without MediaMTX. */
class AuthTest {
    private static final String PASSWORD = "correct horse";
    private static final Map<String, Object> VIEWER = Map.of("admin", false, "allCameras", false, "cameras", List.of("door"));

    @TempDir(cleanup = org.junit.jupiter.api.io.CleanupMode.ON_SUCCESS)
    Path dir;
    private EmbeddedServer server;
    private JsonMapper json;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void start() {
        server = ApplicationContext.run(EmbeddedServer.class, Map.of("camsquirrel.data-dir", dir.toString(), "micronaut.server.port", -1,
                "camsquirrel.media.binary", "no-mediamtx", "camsquirrel.media.webrtc-port", 1, "camsquirrel.media.api-port", 1));
        json = server.getApplicationContext().getBean(JsonMapper.class);
        Database db = server.getApplicationContext().getBean(Database.class);
        for (String id : List.of("door", "hall")) {
            db.update("INSERT INTO camera (id, name, host, port, path, username, enabled) VALUES (?, ?, '10.0.0.5', 554, '/a', 'me', 0)", id, id);
            db.update("INSERT INTO motion_event (camera_id, started_at, ended_at, next_photo_at) VALUES (?, 1000, 2000, 9000)", id);
            db.update("INSERT INTO segment (camera_id, rel_path, started_at, duration_ms, init_size, size, pcm_track, undecided) VALUES (?, ?, 1000, 1000, 1, 2, 0, 0)", id, id);
            db.update("INSERT INTO segment_copy (segment_id, store, state) SELECT id, 'LOCAL', 'STORED' FROM segment WHERE camera_id = ?", id);
        }
    }

    @AfterEach
    void stop() {
        server.close();
    }

    /** A browser: it keeps its cookie. */
    private final class Browser {
        String cookie = "";
        String setCookie = "";
        String contentType = "application/json";
        Map<String, String> headers = Map.of();

        HttpResponse<String> send(String method, String path, Object body) throws Exception {
            HttpRequest.Builder r = HttpRequest.newBuilder(URI.create(server.getURL() + path)).header("Cookie", cookie)
                    .header("Content-Type", contentType)
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            headers.forEach(r::header);
            HttpResponse<String> response = http.send(r.build(), HttpResponse.BodyHandlers.ofString());
            response.headers().firstValue("Set-Cookie").ifPresent(c -> {
                setCookie = c;
                cookie = c.substring(0, c.indexOf(';'));
            });
            return response;
        }

        int status(String method, String path, Object body) throws Exception {
            return send(method, path, body).statusCode();
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> ok(String method, String path, Object body) throws Exception {
            HttpResponse<String> r = send(method, path, body);
            assertEquals(2, r.statusCode() / 100, method + " " + path + ": " + r.statusCode() + " " + r.body());
            return r.body().isEmpty() ? Map.of() : json.readValue(r.body(), Map.class);
        }
    }

    private Browser admin() throws Exception {
        Browser b = new Browser();
        b.ok("POST", "/api/auth/setup", Map.of("name", "Walter", "password", PASSWORD));
        return b;
    }

    private Browser login(String name, String password) throws Exception {
        Browser b = new Browser();
        b.ok("POST", "/api/auth/login", Map.of("name", name, "password", password));
        return b;
    }

    private String code() throws Exception {
        return Files.readString(dir.resolve(FileCode.FILE)).strip();
    }

    /** A new endpoint without a decision about its access must not be open. */
    @Test
    void everyRouteNeedsALoginExceptThese() throws Exception {
        Set<String> open = new TreeSet<>();
        Set<String> forViewers = new TreeSet<>();
        Browser admin = admin();
        admin.ok("POST", "/api/users", Map.of("name", "Viewer", "password", PASSWORD, "permissions", VIEWER));
        Browser viewer = login("Viewer", PASSWORD);
        List<String[]> routes = server.getApplicationContext().getBean(Router.class).uriRoutes()
                .map(r -> new String[]{r.getHttpMethodName(), r.getUriMatchTemplate().toString()}).toList();
        assertTrue(routes.size() > 25, "routes: " + routes.size());
        for (String[] r : routes) {
            if (r[0].equals("HEAD") || r[0].equals("OPTIONS")) continue;
            String path = r[1].replaceAll("\\{[^}]*}", "1");
            // Another content type finds no route, and the answer then tells nothing.
            Browser stranger = new Browser();
            stranger.contentType = viewer.contentType = path.endsWith("/whep") ? "application/sdp"
                    : path.startsWith("/internal") ? "application/x-www-form-urlencoded" : "application/json";
            int anonymous = stranger.status(r[0], path, null);
            if (anonymous != 401) open.add(r[0] + " " + r[1]);
            else if (viewer.status(r[0], path, null) != 403) forViewers.add(r[0] + " " + r[1]);
        }
        assertEquals(new TreeSet<>(Set.of("GET /api/auth/state", "POST /api/auth/code", "POST /api/auth/setup", "POST /api/auth/login",
                "POST /api/auth/reset", "POST /api/auth/logout", "POST /api/auth/join/scan", "POST /api/auth/join/complete",
                "POST /api/auth/join/state", "POST /internal/segments")), open);
        assertEquals(new TreeSet<>(Set.of("GET /api/cameras", "GET /api/cameras/{cameraId}/segments", "GET /api/cameras/{cameraId}/recorded", "GET /api/cameras/{cameraId}/playlist.m3u8", "GET /api/cameras/{cameraId}/video.mp4",
                "GET /api/segments/{id}/init.mp4", "GET /api/segments/{id}/media.m4s", "GET /api/events", "GET /api/photos/{id}.jpg",
                "POST /api/live/{cameraId}/whep", "DELETE /api/live/{cameraId}/whep/{session}", "PUT /api/auth/password", "GET /api/settings/live",
                "POST /api/auth/logout-others", "POST /api/auth/unlock", "POST /api/devices/codes", "GET /api/devices/codes/{id}", "DELETE /api/devices/codes/{id}")), forViewers);
        assertEquals(401, new Browser().status("GET", "/no-such-page", null));
    }

    private void lockAll() {
        server.getApplicationContext().getBean(Database.class).update("UPDATE session SET unlocked_until = ?", System.currentTimeMillis() - 1);
    }

    /** A new endpoint that changes something must ask for the password. */
    @Test
    void everyChangeOfAnAdministratorNeedsThePasswordExceptThese() throws Exception {
        Browser admin = admin();
        lockAll();
        Set<String> free = new TreeSet<>();
        int refused = 0;
        for (var route : server.getApplicationContext().getBean(Router.class).uriRoutes().toList()) {
            String method = route.getHttpMethodName(), template = route.getUriMatchTemplate().toString();
            if (Set.of("GET", "HEAD", "OPTIONS").contains(method) || template.startsWith("/api/auth") || template.startsWith("/internal")) continue;
            admin.contentType = template.endsWith("/whep") ? "application/sdp" : "application/json";
            HttpResponse<String> r = admin.send(method, template.replaceAll("\\{[^}]*}", "1"), null);
            if (r.statusCode() == 403 && r.body().contains("\"locked\":true")) refused++;
            else free.add(method + " " + template);
        }
        assertEquals(new TreeSet<>(Set.of("POST /api/live/{cameraId}/whep", "DELETE /api/live/{cameraId}/whep/{session}",
                "POST /api/cameras/{id}/retry", "DELETE /api/devices/codes/{id}")), free);
        assertTrue(refused > 15, "refused: " + refused);
    }

    @Test
    void thePasswordUnlocksOnlyThisBrowserForAnHour() throws Exception {
        Browser admin = admin();
        assertTrue(admin.setCookie.contains("Max-Age=34560000"), "the browser keeps the login when it closes: " + admin.setCookie);
        Browser other = login("Walter", PASSWORD);
        Map<String, Object> change = Map.of("namePosition", "TOP_RIGHT");
        admin.ok("PUT", "/api/settings/live", change);
        lockAll();
        assertEquals(403, admin.status("PUT", "/api/settings/live", change));
        admin.ok("GET", "/api/settings/retention", null);
        assertEquals(400, admin.status("POST", "/api/auth/unlock", Map.of("password", "wrong")));
        assertEquals(403, admin.status("PUT", "/api/settings/live", change));
        skipPause();
        admin.ok("POST", "/api/auth/unlock", Map.of("password", PASSWORD));
        admin.ok("PUT", "/api/settings/live", change);
        int seconds = ((Number) admin.ok("GET", "/api/auth/state", null).get("unlockedSeconds")).intValue();
        assertTrue(seconds > 3500 && seconds <= 3600, "seconds: " + seconds);
        assertEquals(403, other.status("PUT", "/api/settings/live", change));
        admin.ok("POST", "/api/auth/lock", null);
        assertEquals(403, admin.status("PUT", "/api/settings/live", change));
    }

    @Test
    void theFirstUserIsAnAdministratorAndTheOnlyOneWithoutAnInvitation() throws Exception {
        Browser anonymous = new Browser();
        assertEquals(true, anonymous.ok("GET", "/api/auth/state", null).get("setup"));
        assertEquals(400, anonymous.status("POST", "/api/auth/setup", Map.of("name", "Walter", "password", "short")));
        Browser admin = admin();
        assertTrue(admin.setCookie.contains("HTTPOnly") || admin.setCookie.contains("HttpOnly"), admin.setCookie);
        assertTrue(admin.setCookie.contains("SameSite=Lax"), admin.setCookie);
        assertEquals(200, admin.status("GET", "/api/system", null));
        assertEquals(400, anonymous.status("POST", "/api/auth/setup", Map.of("name", "Other", "password", PASSWORD)));
        assertEquals(false, anonymous.ok("GET", "/api/auth/state", null).get("setup"));
    }

    @Test
    void anotherComputerNeedsTheCodeOfTheFileForTheFirstAccount() throws Exception {
        Browser phone = new Browser();
        // The first address is invented by the phone, the last one comes from the proxy.
        phone.headers = Map.of("X-Forwarded-For", "127.0.0.1, 192.168.1.20");
        assertEquals(true, phone.ok("GET", "/api/auth/state", null).get("setupCode"));
        Map<String, Object> account = Map.of("name", "Walter", "password", PASSWORD);
        assertEquals(400, phone.status("POST", "/api/auth/setup", account));
        phone.ok("POST", "/api/auth/code", null);
        assertEquals(400, phone.status("POST", "/api/auth/setup", Map.of("name", "Walter", "password", PASSWORD, "code", "AAAA-AAAA-AAAA")));
        phone.ok("POST", "/api/auth/setup", Map.of("name", "Walter", "password", PASSWORD, "code", code().toLowerCase().replace("-", " ")));
        assertFalse(Files.exists(dir.resolve(FileCode.FILE)));
    }

    @Test
    void aViewerSeesOnlyTheirCameras() throws Exception {
        Browser admin = admin();
        admin.ok("POST", "/api/users", Map.of("name", "Viewer", "password", PASSWORD, "permissions", VIEWER));
        Browser viewer = login(" viewer ", PASSWORD);
        String cameras = viewer.send("GET", "/api/cameras", null).body();
        assertTrue(cameras.contains("\"door\"") && !cameras.contains("hall") && !cameras.contains("10.0.0.5") && !cameras.contains("\"me\""), cameras);
        String events = viewer.send("GET", "/api/events?from=0&to=9999", null).body();
        assertTrue(events.contains("\"door\"") && !events.contains("hall"), events);
        assertEquals(404, viewer.status("GET", "/api/events?from=0&to=9999&camera=hall", null));
        assertEquals(200, viewer.status("GET", "/api/cameras/door/playlist.m3u8?from=0&to=9999", null));
        assertEquals(404, viewer.status("GET", "/api/cameras/hall/playlist.m3u8?from=0&to=9999", null));
        assertEquals(404, viewer.status("GET", "/api/cameras/hall/segments?from=0&to=9999", null));
        assertEquals(404, viewer.status("GET", "/api/segments/2/media.m4s", null));
        assertEquals(500, viewer.status("GET", "/api/segments/1/media.m4s", null), "allowed, but there is no file");

        // A change applies to the open session.
        long id = server.getApplicationContext().getBean(UserRepository.class).find("Viewer").orElseThrow().id();
        admin.ok("PUT", "/api/users/" + id + "/permissions", Map.of("admin", false, "allCameras", false, "cameras", List.of("hall")));
        assertEquals(404, viewer.status("GET", "/api/cameras/door/playlist.m3u8?from=0&to=9999", null));
        admin.ok("DELETE", "/api/users/" + id, null);
        assertEquals(401, viewer.status("GET", "/api/cameras", null));
    }

    @Test
    void theLastAdministratorStays() throws Exception {
        Browser admin = admin();
        long id = server.getApplicationContext().getBean(UserRepository.class).find("walter").orElseThrow().id();
        assertEquals(400, admin.status("PUT", "/api/users/" + id + "/permissions", VIEWER));
        assertEquals(400, admin.status("DELETE", "/api/users/" + id, null));
        assertEquals(200, admin.status("GET", "/api/users", null));
    }

    @Test
    void aNewUserJoinsWithAQrCode() throws Exception {
        Browser admin = admin();
        for (boolean permissionsFirst : List.of(true, false)) {
            Map<String, Object> invite = admin.ok("POST", "/api/invites", Map.of());
            String path = "/api/invites/" + invite.get("id");
            assertEquals("OPEN", admin.ok("GET", path, null).get("state"));

            Browser phone = new Browser();
            Object claim = phone.ok("POST", "/api/auth/join/scan", Map.of("token", invite.get("token"))).get("claim");
            assertEquals("SCANNED", admin.ok("GET", path, null).get("state"));
            assertEquals(400, new Browser().status("POST", "/api/auth/join/scan", Map.of("token", invite.get("token"))), "only one device");

            String name = "Guest " + permissionsFirst;
            assertEquals(400, phone.status("POST", "/api/auth/join/complete", Map.of("claim", claim, "name", "WALTER", "password", PASSWORD)));
            if (permissionsFirst) admin.ok("PUT", path + "/permissions", VIEWER);
            assertEquals(401, phone.status("GET", "/api/cameras", null));
            Map<String, Object> state = phone.ok("POST", "/api/auth/join/complete", Map.of("claim", claim, "name", name, "password", PASSWORD));
            if (!permissionsFirst) {
                assertEquals("NAMED", state.get("state"));
                assertEquals(401, phone.status("GET", "/api/cameras", null), "no access before the permissions");
                assertEquals(name, admin.ok("GET", path, null).get("name"));
                admin.ok("PUT", path + "/permissions", VIEWER);
                state = phone.ok("POST", "/api/auth/join/state", Map.of("claim", claim));
            }
            assertEquals("DONE", state.get("state"));
            assertEquals("DONE", admin.ok("GET", path, null).get("state"));
            assertEquals(200, phone.status("GET", "/api/cameras", null));
            assertEquals(403, phone.status("GET", "/api/users", null));
        }
    }

    @Test
    void aQrCodeSignsInAnotherDeviceOfTheSamePerson() throws Exception {
        Browser admin = admin();
        admin.ok("POST", "/api/users", Map.of("name", "Viewer", "password", PASSWORD, "permissions", VIEWER));
        Browser other = login("Viewer", PASSWORD);
        for (Browser browser : List.of(admin, login("Viewer", PASSWORD))) {
            lockAll();
            HttpResponse<String> refused = browser.send("POST", "/api/devices/codes", null);
            assertEquals(403, refused.statusCode());
            assertTrue(refused.body().contains("\"locked\":true"), refused.body());
            browser.ok("POST", "/api/auth/unlock", Map.of("password", PASSWORD));
            Map<String, Object> code = browser.ok("POST", "/api/devices/codes", null);
            String path = "/api/devices/codes/" + code.get("id");
            assertEquals(null, browser.ok("GET", path, null).get("device"));
            assertEquals(400, (browser == admin ? other : admin).status("GET", path, null), "only the person who shows it");
            (browser == admin ? other : admin).ok("DELETE", path, null);

            Browser phone = new Browser();
            Map<String, Object> join = phone.ok("POST", "/api/auth/join/scan", Map.of("token", code.get("token"), "device", " Pixel\n9 "));
            assertEquals("DEVICE", join.get("kind"));
            assertEquals("DONE", join.get("state"));
            assertEquals(null, join.get("claim"));
            assertEquals("Pixel9", browser.ok("GET", path, null).get("device"));
            assertEquals(browser.ok("GET", "/api/auth/state", null).get("user"), phone.ok("GET", "/api/auth/state", null).get("user"));
            assertEquals(200, browser.status("GET", "/api/cameras", null), "the browser stays signed in");
            assertEquals(403, phone.status("POST", "/api/devices/codes", null), "the phone cannot add a third device without the password");
            assertEquals(403, phone.status("PUT", "/api/settings/live", Map.of("namePosition", "TOP_RIGHT")));

            Browser thief = new Browser();
            assertEquals(400, thief.status("POST", "/api/auth/join/scan", Map.of("token", code.get("token"))), "only one device");
            assertEquals("", thief.cookie);
        }
        login("Walter", PASSWORD); // The password is the same.
    }

    @Test
    void theCodeForADeviceEndsWithTheOtherSessions() throws Exception {
        Browser admin = admin();
        List<Map<String, Object>> codes = new java.util.ArrayList<>();
        codes.add(admin.ok("POST", "/api/devices/codes", null));
        admin.ok("DELETE", "/api/devices/codes/" + codes.getFirst().get("id"), null);
        codes.add(admin.ok("POST", "/api/devices/codes", null));
        codes.add(admin.ok("POST", "/api/devices/codes", null)); // Replaces the one before.
        admin.ok("POST", "/api/auth/logout-others", null);
        codes.add(admin.ok("POST", "/api/devices/codes", null));
        admin.ok("PUT", "/api/auth/password", Map.of("current", PASSWORD, "password", "another password"));
        for (Map<String, Object> code : codes) {
            assertEquals(400, new Browser().status("POST", "/api/auth/join/scan", Map.of("token", code.get("token"))));
        }
    }

    @Test
    void theCodeForADeviceIsShort() {
        java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1000);
        java.time.Clock clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now.get()); }
        };
        UserRepository users = server.getApplicationContext().getBean(UserRepository.class);
        User user = users.insertFirst("Walter", "x");
        Invites invites = new Invites(users, clock);
        String token = invites.createForDevice(user).token();
        now.addAndGet(119_000);
        assertEquals(Invites.State.DONE, invites.scan(token, null).progress().state());
        String late = invites.createForDevice(user).token();
        now.addAndGet(121_000);
        org.junit.jupiter.api.Assertions.assertThrows(camsquirrel.InputException.class, () -> invites.scan(late, null));
    }

    @Test
    void aCancelledQrCodeDoesNotWork() throws Exception {
        Browser admin = admin();
        Map<String, Object> invite = admin.ok("POST", "/api/invites", Map.of());
        Browser phone = new Browser();
        Object claim = phone.ok("POST", "/api/auth/join/scan", Map.of("token", invite.get("token"))).get("claim");
        admin.ok("DELETE", "/api/invites/" + invite.get("id"), null);
        assertEquals(400, phone.status("POST", "/api/auth/join/complete", Map.of("claim", claim, "name", "Guest", "password", PASSWORD)));
    }

    @Test
    void aForgottenPasswordIsReplacedWithTheFileOrWithAQrCode() throws Exception {
        Browser admin = admin();
        Browser forgetful = new Browser();
        forgetful.ok("POST", "/api/auth/code", null);
        String code = code();
        forgetful.ok("POST", "/api/auth/code", null);
        assertEquals(code, code(), "a second request does not disturb the first one");
        assertEquals(400, forgetful.status("POST", "/api/auth/reset", Map.of("name", "nobody", "password", "new password", "code", code)));
        forgetful.ok("POST", "/api/auth/reset", Map.of("name", "walter", "password", "new password", "code", code));
        assertEquals(200, forgetful.status("GET", "/api/users", null));
        assertEquals(401, admin.status("GET", "/api/users", null), "the old sessions end");
        assertEquals(400, new Browser().status("POST", "/api/auth/reset", Map.of("name", "walter", "password", "new password", "code", code)), "one time");
        assertEquals(400, new Browser().status("POST", "/api/auth/login", Map.of("name", "walter", "password", PASSWORD)));

        long id = server.getApplicationContext().getBean(UserRepository.class).find("walter").orElseThrow().id();
        Map<String, Object> invite = forgetful.ok("POST", "/api/invites", Map.of("userId", id));
        Browser phone = new Browser();
        Map<String, Object> scan = phone.ok("POST", "/api/auth/join/scan", Map.of("token", invite.get("token")));
        assertEquals("Walter", scan.get("name"));
        assertEquals("DONE", phone.ok("POST", "/api/auth/join/complete", Map.of("claim", scan.get("claim"), "password", "third password")).get("state"));
        assertEquals(200, phone.status("GET", "/api/users", null));
        login("Walter", "third password");
    }

    @Test
    void changesThePasswordAndSignsOut() throws Exception {
        Browser admin = admin();
        Browser other = login("Walter", PASSWORD);
        assertEquals(400, admin.status("PUT", "/api/auth/password", Map.of("current", "wrong", "password", "new password")));
        skipPause();
        admin.ok("PUT", "/api/auth/password", Map.of("current", PASSWORD, "password", "new password"));
        assertEquals(401, other.status("GET", "/api/cameras", null));
        String cookie = admin.cookie;
        admin.ok("POST", "/api/auth/logout", null);
        admin.cookie = cookie;
        assertEquals(401, admin.status("GET", "/api/cameras", null), "the server forgets the session too");
    }

    private HttpResponse<String> attempt(String name, String password) throws Exception {
        return new Browser().send("POST", "/api/auth/login", Map.of("name", name, "password", password));
    }

    /** Ends the pause without waiting. */
    private void skipPause() {
        server.getApplicationContext().getBean(Database.class).update("UPDATE login_failure SET next_at = 0");
    }

    @Test
    void locksAnAccountAfterFiveWrongPasswords() throws Exception {
        Browser admin = admin();
        admin.ok("POST", "/api/users", Map.of("name", "Guest", "password", PASSWORD, "permissions", VIEWER));
        Browser guest = login("Guest", PASSWORD);
        // The answers must not tell that "nobody" does not exist.
        for (String name : List.of("Guest", "nobody")) {
            for (int pause : List.of(1, 3, 9, 27)) {
                HttpResponse<String> wrong = attempt(name, "wrong password");
                assertEquals(400, wrong.statusCode());
                assertTrue(wrong.body().contains("\"waitSeconds\":" + pause + "}"), wrong.body());
                assertEquals(429, attempt(name, PASSWORD).statusCode(), "also a correct password must wait");
                skipPause();
            }
            assertEquals(423, attempt(name, "wrong password").statusCode());
            skipPause();
            assertEquals(423, attempt(name.toUpperCase(), PASSWORD).statusCode(), "locked, also with the correct password");
        }
        assertEquals(200, guest.status("GET", "/api/cameras", null), "an open session continues");
        assertTrue(admin.send("GET", "/api/users", null).body().contains("\"locked\":true"));
        long id = server.getApplicationContext().getBean(UserRepository.class).find("Guest").orElseThrow().id();
        assertEquals(403, guest.status("POST", "/api/users/" + id + "/unlock", null));
        admin.ok("POST", "/api/users/" + id + "/unlock", null);
        login("Guest", PASSWORD);
        assertFalse(admin.send("GET", "/api/users", null).body().contains("\"locked\":true"));
    }

    @Test
    void aCorrectPasswordEndsTheSeries() throws Exception {
        admin();
        for (int i = 0; i < 4; i++) {
            attempt("Walter", "wrong password");
            skipPause();
        }
        login("Walter", PASSWORD);
        assertTrue(attempt("Walter", "wrong password").body().contains("4 attempts left"));
    }

    @Test
    void manyAttemptsAtTheSameTimeDoNotAvoidThePause() throws Exception {
        admin();
        List<java.util.concurrent.CompletableFuture<Integer>> all = java.util.stream.IntStream.range(0, 8)
                .mapToObj(i -> java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    try {
                        return attempt("Walter", "wrong " + i).statusCode();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }, r -> Thread.ofVirtual().start(r))).toList();
        assertEquals(1, all.stream().filter(f -> f.join() == 400).count());
    }

    /** The only administrator has nobody else to ask. */
    @Test
    void theCodeOfTheFileUnlocksAnAccount() throws Exception {
        admin();
        for (int i = 0; i < 5; i++) {
            attempt("Walter", "wrong password");
            skipPause();
        }
        assertEquals(423, attempt("Walter", PASSWORD).statusCode());
        new Browser().ok("POST", "/api/auth/code", null);
        new Browser().ok("POST", "/api/auth/reset", Map.of("name", "Walter", "password", "new password", "code", code()));
        login("Walter", "new password");
    }

    /** A transaction that reads first and then writes, while another one writes: it waits, SQLite does not refuse it. */
    @Test
    void transactionsWaitForEachOther() throws Exception {
        camsquirrel.Database database = server.getApplicationContext().getBean(camsquirrel.Database.class);
        String sql = "INSERT INTO setting (name, value) VALUES (?, 'x') ON CONFLICT (name) DO UPDATE SET value = 'y'";
        Thread other = new Thread(() -> database.update(sql, "test-b"));
        database.transaction(s -> {
            s.query(rs -> rs.getString(1), "SELECT value FROM setting");
            other.start();
            try {
                other.join(300);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return s.update(sql, "test-a");
        });
        other.join();
        assertEquals(2, database.query(rs -> rs.getInt(1), "SELECT count(*) FROM setting WHERE name IN ('test-a', 'test-b')").getFirst());
    }

    @Test
    void savesThePositionOfTheNames() throws Exception {
        Browser admin = admin();
        assertEquals("TOP_LEFT", admin.ok("GET", "/api/settings/live", null).get("namePosition"));
        admin.ok("PUT", "/api/settings/live", Map.of("namePosition", "BOTTOM_RIGHT"));
        assertEquals("BOTTOM_RIGHT", admin.ok("GET", "/api/settings/live", null).get("namePosition"));
        assertEquals(400, admin.status("PUT", "/api/settings/live", Map.of()));
    }

    @Test
    void aSwitchChangesOnlyItsOwnValue() throws Exception {
        Browser admin = admin();
        admin.ok("PATCH", "/api/cameras/door", Map.of("record", false));
        Map<String, Object> door = admin.ok("PATCH", "/api/cameras/door", Map.of("enabled", true));
        assertEquals(false, door.get("record"));
        assertEquals(true, door.get("enabled"));
        assertEquals(true, door.get("recordSound"));
        assertEquals("me", door.get("username"));
    }

    @Test
    void theZonesStayUntilSomebodyChangesThem() throws Exception {
        Browser admin = admin();
        String path = "/api/cameras/door/zones";
        List<?> zones = List.of(Map.of("points", List.of(Map.of("x", 0.1, "y", 0.2), Map.of("x", 0.9, "y", 0.2), Map.of("x", 0.5, "y", 1.0))));
        assertEquals("[]", admin.send("GET", path, null).body());
        assertEquals(204, admin.status("PUT", path, zones));
        String saved = admin.send("GET", path, null).body();
        assertTrue(saved.contains("0.9"), saved);
        admin.ok("PATCH", "/api/cameras/door", Map.of("record", false));
        admin.ok("PUT", "/api/cameras/door", Map.of("name", "Door", "host", "10.0.0.9", "path", "/b"));
        assertEquals(saved, admin.send("GET", path, null).body());

        for (List<?> points : List.of(List.of(Map.of("x", 0, "y", 0), Map.of("x", 1, "y", 1)),
                List.of(Map.of("x", 0, "y", 0), Map.of("x", 1.5, "y", 1), Map.of("x", 0, "y", 1)),
                List.of(Map.of("x", 0.5, "y", 0.5), Map.of("x", 0.5001, "y", 0.5), Map.of("x", 0.5, "y", 0.5001)))) {
            assertEquals(400, admin.status("PUT", path, List.of(Map.of("points", points))), points.toString());
        }
        assertEquals(saved, admin.send("GET", path, null).body());
        assertEquals(404, admin.status("PUT", "/api/cameras/nothing/zones", zones));
        assertEquals(204, admin.status("PUT", path, List.of()));
        assertEquals("[]", admin.send("GET", path, null).body());
    }

    @Test
    void refusesARequestOfAnotherSite() throws Exception {
        Browser admin = admin();
        HttpClient old = HttpClient.newHttpClient();
        for (String origin : List.of("http://127.0.0.1:8485", "null", "https://evil.example")) {
            HttpRequest r = HttpRequest.newBuilder(URI.create(server.getURL() + "/api/cameras/order")).header("Cookie", admin.cookie)
                    .header("Content-Type", "application/json").header("Origin", origin).POST(HttpRequest.BodyPublishers.ofString("[]")).build();
            assertEquals(403, old.send(r, HttpResponse.BodyHandlers.ofString()).statusCode(), origin);
        }
        admin.headers = Map.of("Origin", "http://" + server.getURL().getAuthority());
        assertEquals(204, admin.status("POST", "/api/cameras/order", List.of()));
    }

    @Test
    void storesNoSecretInTheDatabase() throws Exception {
        Browser admin = admin();
        Database db = server.getApplicationContext().getBean(Database.class);
        String token = admin.cookie.substring(admin.cookie.indexOf('=') + 1);
        assertNotEquals(token, db.query(rs -> rs.getString(1), "SELECT token_hash FROM session").getFirst());
        assertTrue(db.query(rs -> rs.getString(1), "SELECT password FROM app_user").getFirst().startsWith("600000$"));
    }
}
