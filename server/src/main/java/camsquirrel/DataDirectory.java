package camsquirrel;

import io.micronaut.context.annotation.Value;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.jdbc.BasicJdbcConfiguration;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Map;

/**
 * Creates the data directory before the first database connection: SQLite does not create folders. Also makes sure that only
 * one CamSquirrel uses it: a second one would stop the MediaMTX of the first one.
 */
@Singleton
class DataDirectory implements BeanCreatedEventListener<BasicJdbcConfiguration> {
    private final Path dir;
    private FileChannel lock;

    DataDirectory(@Value("${camsquirrel.data-dir}") String dir) {
        this.dir = Path.of(dir).toAbsolutePath();
    }

    /** The folder for the data of a user on this system. The setting camsquirrel.data-dir replaces it. */
    static Path standard(String os, Map<String, String> environment, String home) {
        String system = os.toLowerCase(Locale.ROOT);
        if (system.startsWith("windows")) {
            String local = environment.get("LOCALAPPDATA");
            return (local == null || local.isBlank() ? Path.of(home, "AppData", "Local") : Path.of(local)).resolve("CamSquirrel");
        }
        if (system.startsWith("mac")) return Path.of(home, "Library", "Application Support", "CamSquirrel");
        String data = environment.get("XDG_DATA_HOME");
        // The specification of XDG ignores a relative path.
        return (data == null || !data.startsWith("/") ? Path.of(home, ".local", "share") : Path.of(data)).resolve("camsquirrel");
    }

    @Override
    public BasicJdbcConfiguration onCreated(BeanCreatedEvent<BasicJdbcConfiguration> event) {
        try {
            Files.createDirectories(dir);
            if (lock == null) lock = lock(dir.resolve("camsquirrel.lock"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return event.getBean();
    }

    private static FileChannel lock(Path file) throws IOException {
        FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (channel.tryLock() != null) return channel;
        } catch (OverlappingFileLockException e) {
            // In the same process.
        }
        channel.close();
        throw new IllegalStateException("Another CamSquirrel already uses the folder " + file.getParent() + ".");
    }

    @PreDestroy
    void close() throws IOException {
        if (lock != null) lock.close();
    }
}
