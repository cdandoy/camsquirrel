package camsquirrel.auth;

import camsquirrel.InputException;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Locale;

/** A code in a file of the data folder. Who types it has access to the computer of the server, and can set a password. */
@Singleton
class FileCode {
    static final String FILE = "access-code.txt";
    static final Duration VALID = Duration.ofMinutes(15);
    private static final Logger LOG = LoggerFactory.getLogger(FileCode.class);

    private final Path file;
    private @Nullable String code;
    private long validUntil;

    FileCode(@Value("${camsquirrel.data-dir}") String dataDir) throws IOException {
        file = Path.of(dataDir).toAbsolutePath().normalize().resolve(FILE);
        Files.deleteIfExists(file); // Of the previous run.
    }

    /** Everybody can ask for it, so a valid code stays: nobody can disturb the person who reads the file. */
    synchronized void write() throws IOException {
        if (code != null && System.currentTimeMillis() < validUntil && Files.exists(file)) return;
        String created = Tokens.readable();
        Files.deleteIfExists(file);
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        }
        Files.writeString(file, created + System.lineSeparator());
        code = created;
        validUntil = System.currentTimeMillis() + VALID.toMillis();
        LOG.warn("Someone asked to set a password. The code is in {}", file);
    }

    synchronized void check(@Nullable String typed) {
        String expected = code;
        if (expected == null || System.currentTimeMillis() >= validUntil || typed == null
                || !Tokens.same(plain(expected), plain(typed))) {
            throw new InputException("This code is not correct, or it is too old.");
        }
    }

    /** A code works one time. */
    synchronized void used() {
        code = null;
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            LOG.warn("Cannot delete {}: {}", file, e.getMessage());
        }
    }

    private static String plain(String code) {
        return code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }
}
