package camsquirrel.store;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * An encrypted object: "CSQ1", the id of the key (8 bytes), a random salt (16 bytes), and then the content with
 * AES-256-GCM. The salt gives each object its own AES key, so the nonce can always be 0. The name of the object is
 * authenticated too: nobody can exchange two objects.
 */
public final class VideoCipher {
    private static final byte[] MAGIC = "CSQ1".getBytes(StandardCharsets.US_ASCII);
    private static final int ID = 8;
    private static final int SALT = 16;
    private static final int HEADER = MAGIC.length + ID + SALT;
    private static final int TAG = 16;
    /** An object is larger than its content by this number of bytes. */
    public static final int OVERHEAD = HEADER + TAG;
    private static final SecureRandom RANDOM = new SecureRandom();

    private VideoCipher() {
    }

    public static byte[] encrypt(VideoKeys.Key key, String name, byte[] content) {
        byte[] salt = new byte[SALT];
        RANDOM.nextBytes(salt);
        byte[] header = ByteBuffer.allocate(HEADER).put(MAGIC).put(HexFormat.of().parseHex(key.id())).put(salt).array();
        try {
            byte[] result = Arrays.copyOf(header, content.length + OVERHEAD);
            cipher(Cipher.ENCRYPT_MODE, key, header, name).doFinal(content, 0, content.length, result, HEADER);
            return result;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] decrypt(VideoKeys keys, String name, byte[] object) throws IOException {
        String id = keyId(object);
        VideoKeys.Key key = keys.find(id).orElseThrow(() -> new IOException("There is no key " + id + " for " + name));
        return decrypt(key, name, object);
    }

    public static byte[] decrypt(VideoKeys.Key key, String name, byte[] object) throws IOException {
        if (!keyId(object).equals(key.id())) throw new IOException("Another key encrypted " + name);
        try {
            return cipher(Cipher.DECRYPT_MODE, key, Arrays.copyOf(object, HEADER), name).doFinal(object, HEADER, object.length - HEADER);
        } catch (AEADBadTagException e) {
            throw new IOException(name + " is damaged, or someone changed it");
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private static String keyId(byte[] object) throws IOException {
        if (object.length < OVERHEAD || !Arrays.equals(object, 0, MAGIC.length, MAGIC, 0, MAGIC.length)) throw new IOException("Not an encrypted object");
        return HexFormat.of().formatHex(object, MAGIC.length, MAGIC.length + ID);
    }

    private static Cipher cipher(int mode, VideoKeys.Key key, byte[] header, String name) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.bytes(), "HmacSHA256"));
        SecretKeySpec aes = new SecretKeySpec(mac.doFinal(header), "AES");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, aes, new GCMParameterSpec(TAG * 8, new byte[12]));
        cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
