package camsquirrel.store;

import camsquirrel.Database;
import camsquirrel.InputException;
import io.micronaut.context.ApplicationContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RemoteStorageTest {
    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    Path dir;
    private FakeS3 s3;
    private Map<String, byte[]> objects;
    private ApplicationContext context;
    private Database database;
    private RemoteStorage storage;
    private RemoteStorageController controller;

    @BeforeEach
    void start() throws IOException {
        s3 = new FakeS3();
        objects = s3.objects;
        open();
        // 1: on both stores. 2: only on S3. 3: waits for its upload. 4: without motion, only local.
        for (int id = 1; id <= 4; id++) {
            database.update("INSERT INTO segment (id, camera_id, rel_path, started_at, duration_ms, init_size, size, pcm_track) VALUES (?, 'door', ?, 0, 1, 1, 1, 0)", id, "f" + id);
        }
        database.update("UPDATE segment SET undecided = 2 WHERE id = 4");
        for (String copy : List.of("1 LOCAL STORED", "1 REMOTE STORED", "2 REMOTE STORED", "3 LOCAL STORED", "3 REMOTE PENDING", "4 LOCAL STORED")) {
            database.update("INSERT INTO segment_copy (segment_id, store, state, attempts, next_attempt_at) VALUES (?, ?, ?, 0, 99)", (Object[]) copy.split(" "));
        }
    }

    private void open() {
        // Without the scheduled jobs, which would work on these recordings.
        context = ApplicationContext.run(Map.of("camsquirrel.data-dir", dir.toString(), "camsquirrel.media.binary", "no-mediamtx",
                "micronaut.scheduling.enabled", false));
        database = context.getBean(Database.class);
        storage = context.getBean(RemoteStorage.class);
        controller = context.getBean(RemoteStorageController.class);
    }

    @AfterEach
    void stop() {
        context.close();
        s3.close();
    }

    private RemoteStorageController.Input input(boolean enabled, String bucket, String secret) {
        return new RemoteStorageController.Input(enabled, s3.url() + "/", "us-east-1", bucket, "/home/", "key", secret, null, true, false);
    }

    private List<String> copies() {
        return database.query(rs -> rs.getString(1), "SELECT segment_id || ' ' || store || ' ' || state FROM segment_copy ORDER BY 1");
    }

    @Test
    void savesAStoreThatWorksAndKeepsItsSecret() throws IOException {
        assertFalse(storage.configured());
        assertFalse(controller.get().enabled());
        RemoteStorageController.View view = controller.set(input(true, "videos", "top-secret"));
        assertTrue(view.hasSecretKey());
        assertEquals("home/", view.prefix());
        assertTrue(storage.uploads());
        assertTrue(objects.isEmpty(), "the test object is deleted");

        storage.put("a/b.mp4", "0123456789".getBytes(StandardCharsets.UTF_8), null);
        assertEquals("[/videos/home/a/b.mp4]", objects.keySet().toString());
        assertEquals("234", new String(storage.read("a/b.mp4", 2, 3), StandardCharsets.UTF_8));

        assertFalse(database.query(rs -> rs.getString(1), "SELECT value FROM setting").toString().contains("top-secret"));
        context.close();
        open();
        assertTrue(storage.uploads());
        controller.set(input(true, "videos", null)); // Keeps the secret.
        assertEquals("top-secret", storage.settings().secretKey());
    }

    @Test
    void refusesAStoreThatDoesNotWorkAndKeepsThePresentOne() throws IOException {
        controller.set(input(true, "videos", "s"));
        s3.refusal = "SignatureDoesNotMatch";
        assertEquals("The secret key is wrong.", assertThrows(InputException.class, () -> controller.set(input(true, "other", "t"))).getMessage());
        assertEquals("videos", storage.settings().bucket());
        assertEquals("s", storage.settings().secretKey());
        assertThrows(IOException.class, () -> storage.put("a", new byte[1], null));
        assertNotNull(controller.get().error());
        s3.close();
        s3.refusal = null;
        assertTrue(assertThrows(InputException.class, () -> controller.set(input(true, "videos", "s"))).getMessage().startsWith("Cannot reach the store"));
    }

    @Test
    void withoutUploadsNothingWaitsAndTheStoreStaysReadable() throws IOException {
        controller.set(input(true, "videos", "s"));
        assertEquals(new RemoteStorage.Counts(2, 1, 1, 0, 0, 0), storage.counts());
        controller.set(input(false, "videos", null));
        assertFalse(storage.uploads());
        assertTrue(storage.configured());
        assertEquals(List.of("1 LOCAL STORED", "1 REMOTE STORED", "2 REMOTE STORED", "3 LOCAL STORED", "4 LOCAL STORED"), copies());
    }

    /** A new bucket that is first saved without uploads, too. */
    @Test
    void uploadsThatStartAgainIncludeTheLocalRecordings() throws IOException {
        controller.set(input(true, "videos", "s"));
        controller.set(input(false, "videos", null));
        controller.set(input(true, "videos", null));
        assertEquals(List.of("1 LOCAL STORED", "1 REMOTE STORED", "2 REMOTE STORED", "3 LOCAL STORED", "3 REMOTE PENDING", "4 LOCAL STORED"), copies());
        controller.set(input(false, "other", null));
        assertEquals(List.of("1 LOCAL STORED", "3 LOCAL STORED", "4 LOCAL STORED"), copies());
        controller.set(input(true, "other", null));
        assertEquals(List.of("1 LOCAL STORED", "1 REMOTE PENDING", "3 LOCAL STORED", "3 REMOTE PENDING", "4 LOCAL STORED"), copies());
    }

    @Test
    void whatTheRulesExcludeIsNotUploadedLater() throws IOException {
        database.update("UPDATE segment SET upload = 2 WHERE id = 3");
        controller.set(input(false, "videos", "s"));
        controller.set(input(true, "videos", null));
        assertFalse(copies().contains("3 REMOTE PENDING"));
    }

    /** The migration for the installations that lost their queue. */
    @Test
    void queuesTheForgottenUploads() throws IOException {
        String sql;
        try (var in = getClass().getResourceAsStream("/db/migration/V16__forgotten_uploads.sql")) {
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        controller.set(input(false, "videos", "s"));
        database.update(sql);
        assertFalse(copies().contains("3 REMOTE PENDING"), "the uploads are off");
        controller.set(input(true, "videos", null));
        database.update("DELETE FROM segment_copy WHERE state = 'PENDING'");
        database.update(sql);
        assertEquals(List.of("1 LOCAL STORED", "1 REMOTE STORED", "2 REMOTE STORED", "3 LOCAL STORED", "3 REMOTE PENDING", "4 LOCAL STORED"), copies());
    }

    @Test
    void anotherBucketGetsTheRecordingsThatAreStillLocal() throws IOException {
        controller.set(input(true, "videos", "s"));
        controller.set(input(true, "videos", "s"));
        assertTrue(copies().contains("2 REMOTE STORED"), "the same place changes nothing");
        controller.set(input(true, "other", "s"));
        assertEquals(List.of("1 LOCAL STORED", "1 REMOTE PENDING", "3 LOCAL STORED", "3 REMOTE PENDING", "4 LOCAL STORED"), copies());
        assertEquals(3, database.query(rs -> rs.getInt(1), "SELECT count(*) FROM segment").getFirst());
    }

    @Test
    void anAwsProfileGivesTemporaryCredentials() throws IOException {
        Path login = Files.writeString(dir.resolve("login.json"), """
                {"Version": 1, "AccessKeyId": "TEMPORARY", "SecretAccessKey": "s", "SessionToken": "the-token", "Expiration": "2099-01-01T00:00:00Z"}
                """);
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        Path config = Files.writeString(dir.resolve("config"), """
                [profile cameras]
                credential_process = %s "%s"
                [profile broken]
                credential_process = no-such-program
                [profile browser]
                sso_start_url = https://example.com
                sso_region = us-east-1
                sso_account_id = 1
                sso_role_name = x
                """.formatted(windows ? "type" : "cat", login));
        System.setProperty("aws.configFile", config.toString());
        System.setProperty("aws.sharedCredentialsFile", dir.resolve("none").toString());
        try {
            controller.set(input(true, "videos", "s"));
            RemoteStorageController.View view = controller.set(profile("cameras"));
            assertEquals(List.of("broken", "browser", "cameras"), view.profiles());
            assertEquals("cameras", view.profile());
            assertNull(view.accessKey());
            assertFalse(view.hasSecretKey(), "the old key is forgotten");
            storage.put("a", new byte[1], null);
            assertTrue(s3.authorization.contains("Credential=TEMPORARY/"), s3.authorization);
            assertEquals("the-token", s3.token);
            for (String name : List.of("broken", "browser", "missing")) {
                String message = assertThrows(InputException.class, () -> controller.set(profile(name))).getMessage();
                assertTrue(message.startsWith("The AWS profile \"" + name + "\" gives no login: "), message);
            }
            assertEquals("cameras", storage.settings().profile());
            context.close();
            open();
            assertEquals("cameras", storage.settings().profile());
        } finally {
            System.clearProperty("aws.configFile");
            System.clearProperty("aws.sharedCredentialsFile");
        }
    }

    private RemoteStorageController.Input profile(String name) {
        RemoteStorageController.Input i = input(true, "videos", null);
        return new RemoteStorageController.Input(true, i.endpoint(), i.region(), i.bucket(), i.prefix(), null, null, name, true, false);
    }

    @Test
    void checksTheInput() {
        assertThrows(InputException.class, () -> controller.set(input(true, "Not_A_Bucket", "s")));
        assertThrows(InputException.class, () -> controller.set(input(true, "videos", null)));
        assertThrows(InputException.class, () -> controller.set(new RemoteStorageController.Input(true, "file:///x", "r", "videos", null, "k", "s", null, true, false)));
    }
}
