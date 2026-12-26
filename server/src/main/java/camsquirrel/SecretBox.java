package camsquirrel;

import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts the passwords of the cameras with a key of the data directory. It protects a copy of the database alone,
 * not a copy of the whole directory.
 */
@Singleton
public class SecretBox {
    private static final int NONCE = 12;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    public SecretBox(@Value("${camsquirrel.data-dir}") String dataDir) throws IOException {
        Path file = Path.of(dataDir).toAbsolutePath().resolve("secret.key");
        if (!Files.exists(file)) {
            byte[] bytes = new byte[32];
            random.nextBytes(bytes);
            Files.createDirectories(file.getParent());
            if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            }
            Files.write(file, bytes);
        }
        byte[] bytes = Files.readAllBytes(file);
        if (bytes.length != 32) throw new IOException("Not a valid key: " + file);
        key = new SecretKeySpec(bytes, "AES");
    }

    public String encrypt(String text) {
        byte[] nonce = new byte[NONCE];
        random.nextBytes(nonce);
        byte[] secret = crypt(Cipher.ENCRYPT_MODE, nonce, text.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(NONCE + secret.length).put(nonce).put(secret).array());
    }

    public String decrypt(String encrypted) {
        ByteBuffer in = ByteBuffer.wrap(Base64.getDecoder().decode(encrypted));
        byte[] nonce = new byte[NONCE];
        in.get(nonce);
        byte[] secret = new byte[in.remaining()];
        in.get(secret);
        return new String(crypt(Cipher.DECRYPT_MODE, nonce, secret), StandardCharsets.UTF_8);
    }

    private byte[] crypt(int mode, byte[] nonce, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("A stored password does not match secret.key", e);
        }
    }
}
