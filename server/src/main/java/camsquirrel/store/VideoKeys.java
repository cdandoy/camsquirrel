package camsquirrel.store;

import camsquirrel.InputException;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The keys of the recordings in the remote store. Each installation creates its own at its first start, in
 * {@code encryption.keys} of the data folder, one per line. The last one encrypts; the others can still decrypt. Without
 * the key, the recordings are lost: the recovery code is its copy outside this computer.
 * <p>
 * The line of a new key starts with {@code unused}, until just before it encrypts something for the first time. A restore
 * replaces such a key. Without the word, the key stays for ever.
 */
@Singleton
public class VideoKeys {
    private static final Logger LOG = LoggerFactory.getLogger(VideoKeys.class);
    private static final String UNUSED = "unused ";
    private static final int KEY_BYTES = 32;
    private static final int CHECK_BYTES = 4;
    /** The version of the recovery code. */
    private static final String PREFIX = "CSQ1";
    /** Crockford's base 32: without letters that look like digits. */
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

    /** Do not log it. {@code id}: 16 hexadecimal digits that tell nothing about the key. */
    public record Key(String id, byte[] bytes) {
        static Key of(byte[] bytes) {
            return new Key(HexFormat.of().formatHex(sha256("CamSquirrel key id", bytes), 0, 8), bytes);
        }

        /** "CSQ1-XXXX-XXXX-...": the key and a checksum. */
        public String code() {
            byte[] all = Arrays.copyOf(bytes, KEY_BYTES + CHECK_BYTES);
            System.arraycopy(sha256(PREFIX, bytes), 0, all, KEY_BYTES, CHECK_BYTES);
            StringBuilder code = new StringBuilder(PREFIX);
            int buffer = 0, bits = 0, at = 0;
            for (int count = 0; count * 5 < all.length * 8; count++) {
                if (bits < 5) {
                    buffer = buffer << 8 | (at < all.length ? all[at++] & 255 : 0);
                    bits += 8;
                }
                bits -= 5;
                if (count % 4 == 0) code.append('-');
                code.append(ALPHABET.charAt(buffer >> bits & 31));
            }
            return code.toString();
        }

        /** Accepts small letters, other separators, and O, I and L for the digits. */
        public static Key parse(String code) {
            String text = code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
            if (!text.startsWith(PREFIX)) throw new InputException("A recovery code starts with " + PREFIX + ".");
            byte[] all = new byte[KEY_BYTES + CHECK_BYTES];
            int buffer = 0, bits = 0, at = 0;
            for (char c : text.substring(PREFIX.length()).replace('O', '0').replace('I', '1').replace('L', '1').toCharArray()) {
                int value = ALPHABET.indexOf(c);
                if (value < 0) throw mistyped();
                buffer = buffer << 5 | value;
                bits += 5;
                if (bits >= 8) {
                    if (at == all.length) throw mistyped();
                    all[at++] = (byte) (buffer >> bits - 8);
                    bits -= 8;
                }
            }
            byte[] key = Arrays.copyOf(all, KEY_BYTES);
            if (at != all.length || !Arrays.equals(all, KEY_BYTES, all.length, sha256(PREFIX, key), 0, CHECK_BYTES)) throw mistyped();
            return of(key);
        }

        private static InputException mistyped() {
            return new InputException("The recovery code is not complete, or has a typing error.");
        }

        @Override
        public String toString() {
            return "Key " + id;
        }
    }

    private static byte[] sha256(String purpose, byte[] bytes) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            d.update(purpose.getBytes(StandardCharsets.UTF_8));
            return d.digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private final Path file;
    private volatile List<Key> keys;
    /** The current key has not encrypted anything yet, here or in another store. */
    private volatile boolean unused;

    public VideoKeys(@Value("${camsquirrel.data-dir}") String dataDir) throws IOException {
        file = Path.of(dataDir).toAbsolutePath().resolve("encryption.keys");
        if (Files.exists(file)) {
            List<Key> read = new ArrayList<>();
            for (String line : Files.readAllLines(file)) {
                if (line.isBlank()) continue;
                unused = line.startsWith(UNUSED);
                if (unused) line = line.substring(UNUSED.length());
                byte[] bytes = HexFormat.of().parseHex(line.strip());
                if (bytes.length != KEY_BYTES) throw new IOException("Not a valid key in " + file);
                read.add(Key.of(bytes));
            }
            if (read.isEmpty()) throw new IOException("No key in " + file);
            keys = List.copyOf(read);
        } else {
            byte[] bytes = new byte[KEY_BYTES];
            new SecureRandom().nextBytes(bytes);
            save(List.of(Key.of(bytes)), true);
            LOG.info("Created the key for the remote recordings");
        }
    }

    /** Its recovery code is the one to keep. To encrypt, use {@link #forEncryption}. */
    public Key current() {
        return keys.getLast();
    }

    /** The current key. From now on, it is never forgotten. */
    public synchronized Key forEncryption() throws IOException {
        if (unused) save(keys, false);
        return current();
    }

    /** The current one first. */
    public List<Key> all() {
        return keys.reversed();
    }

    public Optional<Key> find(String id) {
        return keys.stream().filter(k -> k.id().equals(id)).findFirst();
    }

    /** Makes it the current one, so that its recovery code stays the right one. Forgets the own key if nothing needs it. */
    public synchronized void use(Key key) throws IOException {
        if (current().id().equals(key.id())) return;
        List<Key> changed = new ArrayList<>(keys);
        if (unused) changed.removeLast();
        changed.removeIf(k -> k.id().equals(key.id()));
        changed.add(key);
        save(changed, false);
    }

    private void save(List<Key> changed, boolean lastIsUnused) throws IOException {
        Files.createDirectories(file.getParent());
        Path unfinished = file.resolveSibling(file.getFileName() + ".tmp");
        Files.deleteIfExists(unfinished);
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.createFile(unfinished, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        }
        Files.write(unfinished, changed.stream()
                .map(k -> (lastIsUnused && k == changed.getLast() ? UNUSED : "") + HexFormat.of().formatHex(k.bytes())).toList());
        Files.move(unfinished, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        keys = List.copyOf(changed);
        unused = lastIsUnused;
    }
}
