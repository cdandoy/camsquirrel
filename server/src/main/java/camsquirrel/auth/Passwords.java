package camsquirrel.auth;

import camsquirrel.InputException;
import org.jspecify.annotations.Nullable;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.Semaphore;

/** PBKDF2-HMAC-SHA256 with the parameters of the OWASP Password Storage Cheat Sheet. Format: iterations$salt$hash. */
final class Passwords {
    static final int MIN_LENGTH = 8;
    private static final int MAX_LENGTH = 200;
    private static final int ITERATIONS = 600_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Each check costs a part of a second of CPU: many of them must not stop the recordings. */
    private static final Semaphore LIMIT = new Semaphore(2);
    private static final String NOBODY = hash("nobody has this password");

    private Passwords() {
    }

    /** The first check in a new process is slow. Do it at the start, not when somebody waits for the login. */
    static void warmUp() {
        matches("", null);
    }

    static String checked(@Nullable String password) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw new InputException("Enter a password of at least " + MIN_LENGTH + " characters.");
        }
        if (password.length() > MAX_LENGTH) throw new InputException("This password is too long.");
        return password;
    }

    static String hash(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        Base64.Encoder b64 = Base64.getEncoder();
        return ITERATIONS + "$" + b64.encodeToString(salt) + "$" + b64.encodeToString(derive(password, salt, ITERATIONS));
    }

    /** @param stored null if the user does not exist: this takes the same time */
    static boolean matches(@Nullable String password, @Nullable String stored) {
        String[] parts = (stored == null ? NOBODY : stored).split("\\$");
        if (password == null || password.length() > MAX_LENGTH) return false;
        Base64.Decoder b64 = Base64.getDecoder();
        byte[] actual = derive(password, b64.decode(parts[1]), Integer.parseInt(parts[0]));
        return MessageDigest.isEqual(actual, b64.decode(parts[2])) && stored != null;
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        LIMIT.acquireUninterruptibly();
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(new PBEKeySpec(password.toCharArray(), salt, iterations, 256)).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            LIMIT.release();
        }
    }
}
