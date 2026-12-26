package camsquirrel.store;

import camsquirrel.Database;
import camsquirrel.SecretBox;
import io.micronaut.serde.ObjectMapper;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/** The S3 store that an administrator configures. The configuration file gives the values until then. */
@Singleton
public class RemoteStorage implements RemoteStore {
    private static final String SETTING = "remote-storage";

    /** {@code stored}: recordings in the store. {@code onlyRemote}: those without a local copy. {@code waiting}: for their upload.
     * {@code undecided}: nobody knows yet if there is a person. */
    public record Counts(long stored, long onlyRemote, long waiting, long undecided, long photos, long photosWaiting) {
    }

    private record Current(RemoteSettings settings, S3Store store) {
    }

    private final Database database;
    private final SecretBox secrets;
    private final ObjectMapper json;
    private final ReentrantLock lock = new ReentrantLock();
    private volatile @Nullable Current current;
    private volatile @Nullable String error;

    RemoteStorage(Database database, SecretBox secrets, ObjectMapper json, @Nullable S3Config file) throws IOException {
        this.database = database;
        this.secrets = secrets;
        this.json = json;
        RemoteSettings settings = load();
        if (settings == null && file != null) {
            settings = new RemoteSettings(true, file.endpoint() == null ? null : file.endpoint().replaceAll("/+$", ""), file.region(), file.bucket(), file.prefix(), file.accessKey(), file.secretKey(), null, file.pathStyle(), false);
        }
        if (settings != null) current = new Current(settings, new S3Store(settings));
    }

    private @Nullable RemoteSettings load() throws IOException {
        String text = database.query(rs -> rs.getString(1), "SELECT value FROM setting WHERE name = ?", SETTING).stream().findFirst().orElse(null);
        if (text == null) return null;
        RemoteSettings s = json.readValue(text, RemoteSettings.class);
        return s.secretKey() == null ? s : s.withSecretKey(secrets.decrypt(s.secretKey()));
    }

    /** Null: nobody has configured a store. */
    public @Nullable RemoteSettings settings() {
        Current c = current;
        return c == null ? null : c.settings;
    }

    /** Tells two stores apart. Without the keys. */
    public String place() {
        RemoteSettings s = settings();
        return s == null ? "" : s.endpoint() + " " + s.bucket() + " " + s.prefix();
    }

    /** Of the last upload, or null if it succeeded. */
    public @Nullable String error() {
        return error;
    }

    public Counts counts() {
        return database.query(rs -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6)), """
                SELECT count(*) FILTER (WHERE state = 'STORED'),
                       count(*) FILTER (WHERE state = 'STORED' AND NOT EXISTS (
                           SELECT 1 FROM segment_copy l WHERE l.segment_id = c.segment_id AND l.store = 'LOCAL')),
                       count(*) FILTER (WHERE state = 'PENDING'),
                       (SELECT count(*) FROM segment WHERE upload = 1 AND undecided = 0),
                       (SELECT count(*) FROM photo_copy WHERE state = 'STORED'),
                       (SELECT count(*) FROM photo_copy WHERE state = 'PENDING')
                FROM segment_copy c WHERE store = 'REMOTE'
                """).getFirst();
    }

    /**
     * Checks the store, and then uses it. Without uploads, the recordings that wait stay local, and those of the store can
     * still be played. When the uploads start again, they include the local recordings of the time without uploads. At
     * another place, the recordings with a local copy are uploaded again and the others are forgotten.
     */
    void change(RemoteSettings settings) throws IOException {
        S3Store store = new S3Store(settings);
        try {
            if (settings.enabled()) store.check();
            String text = json.writeValueAsString(settings.secretKey() == null ? settings : settings.withSecretKey(secrets.encrypt(settings.secretKey())));
            lock.lock();
            try {
                Current old = current;
                boolean starts = settings.enabled() && (old == null || !old.settings.enabled());
                boolean moved = old != null && !old.settings.samePlace(settings);
                database.transaction(s -> {
                    s.update("INSERT INTO setting (name, value) VALUES (?, ?) ON CONFLICT (name) DO UPDATE SET value = excluded.value", SETTING, text);
                    if (moved) {
                        s.update("""
                                DELETE FROM segment_copy WHERE store = 'REMOTE' AND state = 'STORED' AND NOT EXISTS (
                                    SELECT 1 FROM segment_copy l WHERE l.segment_id = segment_copy.segment_id AND l.store = 'LOCAL')
                                """);
                        s.update("DELETE FROM segment WHERE NOT EXISTS (SELECT 1 FROM segment_copy c WHERE c.segment_id = segment.id)");
                        s.update("UPDATE segment_copy SET state = 'PENDING', remote_key = NULL, locked_until = 0 WHERE store = 'REMOTE'");
                        // Those without a local file are forgotten later, see PhotoUploads.
                        s.update("UPDATE photo_copy SET state = 'PENDING', remote_key = NULL, size = 0, locked_until = 0 WHERE state = 'STORED'");
                    }
                    if (starts || settings.enabled() && moved) {
                        // Not those without motion, or not decided yet, or that the rules exclude.
                        s.update("""
                                INSERT INTO segment_copy (segment_id, store, state)
                                SELECT s.id, 'REMOTE', 'PENDING' FROM segment s JOIN segment_copy l ON l.segment_id = s.id AND l.store = 'LOCAL'
                                WHERE s.undecided = 0 AND s.upload = 0 AND NOT EXISTS (SELECT 1 FROM segment_copy r WHERE r.segment_id = s.id AND r.store = 'REMOTE')
                                """);
                    }
                    if (!settings.enabled()) s.update("DELETE FROM segment_copy WHERE store = 'REMOTE' AND state = 'PENDING'");
                    s.update("UPDATE photo_copy SET attempts = 0, next_attempt_at = 0 WHERE state = 'PENDING'");
                    return s.update("UPDATE segment_copy SET attempts = 0, next_attempt_at = 0 WHERE state = 'PENDING'");
                });
                current = new Current(settings, store);
                store = null;
                error = null;
                if (old != null) old.store.close();
            } finally {
                lock.unlock();
            }
        } finally {
            if (store != null) store.close();
        }
    }

    @PreDestroy
    void close() {
        Current c = current;
        if (c != null) c.store.close();
    }

    @Override
    public boolean uploads() {
        Current c = current;
        return c != null && c.settings.enabled();
    }

    @Override
    public boolean configured() {
        return current != null;
    }

    @Override
    public boolean locks() {
        Current c = current;
        return c != null && c.settings.lock();
    }

    @Override
    public Lock lock() {
        return lock;
    }

    private S3Store store() throws IOException {
        Current c = current;
        if (c == null) throw new IOException("There is no remote store");
        return c.store;
    }

    @Override
    public void put(String key, byte[] content, @Nullable Instant lockUntil) throws IOException {
        try {
            store().put(key, content, lockUntil);
            error = null;
        } catch (IOException e) {
            error = e.getMessage();
            throw e;
        }
    }

    @Override
    public byte[] read(String key, long offset, int length) throws IOException {
        return store().read(key, offset, length);
    }

    @Override
    public byte[] read(String key) throws IOException {
        return store().read(key);
    }

    @Override
    public void delete(String key) throws IOException {
        store().delete(key);
    }

    @Override
    public void list(String prefix, Consumer<List<Item>> portion) throws IOException {
        store().list(prefix, portion);
    }
}
