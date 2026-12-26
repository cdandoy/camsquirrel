package camsquirrel.store;

import camsquirrel.InputException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VideoKeysTest {
    @TempDir
    Path dir;
    @TempDir
    Path other;
    @TempDir
    Path fresh;

    @Test
    void eachInstallationHasItsOwnKeyAndKeepsIt() throws IOException {
        VideoKeys keys = new VideoKeys(dir.toString());
        assertEquals(keys.current().id(), new VideoKeys(dir.toString()).current().id());
        assertNotEquals(keys.current().id(), new VideoKeys(other.toString()).current().id());
        Files.writeString(dir.resolve("encryption.keys"), "");
        assertThrows(IOException.class, () -> new VideoKeys(dir.toString()), "never a new key in place of a damaged file");
    }

    @Test
    void theRecoveryCodeIsTheKey() throws IOException {
        for (int i = 0; i < 50; i++) {
            Files.deleteIfExists(dir.resolve("encryption.keys"));
            VideoKeys.Key key = new VideoKeys(dir.toString()).current();
            String code = key.code();
            assertTrue(code.matches("CSQ1(-[0-9A-HJKMNP-TV-Z]{4}){14}-[0-9A-HJKMNP-TV-Z]{2}"), "unexpected form");
            assertArrayEquals(key.bytes(), VideoKeys.Key.parse(code).bytes());
            assertArrayEquals(key.bytes(), VideoKeys.Key.parse(" " + code.toLowerCase().replace("-", " ").replace('0', 'o') + "\n").bytes());
            char last = code.charAt(20);
            String typo = code.substring(0, 20) + (last == '7' ? '8' : '7') + code.substring(21);
            assertThrows(InputException.class, () -> VideoKeys.Key.parse(typo));
            assertThrows(InputException.class, () -> VideoKeys.Key.parse(code.substring(0, code.length() - 3)));
            assertThrows(InputException.class, () -> VideoKeys.Key.parse(code + "AAAA"));
        }
        assertThrows(InputException.class, () -> VideoKeys.Key.parse("hello"));
    }

    @Test
    void anImportedKeyIsUsedAndTheOldOneStays() throws IOException {
        VideoKeys keys = new VideoKeys(dir.toString());
        VideoKeys.Key own = keys.current(), imported = new VideoKeys(other.toString()).current();
        assertEquals(own, keys.forEncryption());
        byte[] before = VideoCipher.encrypt(own, "a", new byte[]{1, 2, 3});
        keys.use(imported);
        keys.use(imported);
        keys = new VideoKeys(dir.toString());
        assertEquals(imported.id(), keys.current().id());
        assertEquals(2, keys.all().size());
        assertArrayEquals(new byte[]{1, 2, 3}, VideoCipher.decrypt(keys, "a", before));
    }

    @Test
    void anImportedKeyReplacesAKeyThatWasNeverUsed() throws IOException {
        new VideoKeys(dir.toString());
        VideoKeys.Key imported = new VideoKeys(other.toString()).current();
        VideoKeys keys = new VideoKeys(dir.toString()); // Also after a restart.
        keys.use(imported);
        assertEquals(List.of(imported.id()), keys.all().stream().map(VideoKeys.Key::id).toList());
        keys = new VideoKeys(dir.toString());
        assertEquals(List.of(imported.id()), keys.all().stream().map(VideoKeys.Key::id).toList());
        keys.use(new VideoKeys(fresh.toString()).current());
        assertEquals(2, keys.all().size(), "an imported key is in use somewhere");
    }

    @Test
    void aUsedKeyStaysAfterARestart() throws IOException {
        new VideoKeys(dir.toString()).forEncryption();
        VideoKeys keys = new VideoKeys(dir.toString());
        keys.use(new VideoKeys(other.toString()).current());
        assertEquals(2, keys.all().size());
    }

    @Test
    void refusesAnObjectThatWasChanged() throws IOException {
        VideoKeys keys = new VideoKeys(dir.toString());
        byte[] content = "a recording".getBytes();
        byte[] object = VideoCipher.encrypt(keys.current(), "a", content);
        assertEquals(content.length + VideoCipher.OVERHEAD, object.length);
        assertFalse(new String(object).contains("recording"));
        assertFalse(java.util.Arrays.equals(object, VideoCipher.encrypt(keys.current(), "a", content)), "another salt each time");
        assertArrayEquals(content, VideoCipher.decrypt(keys, "a", object));
        assertThrows(IOException.class, () -> VideoCipher.decrypt(keys, "b", object), "another name");
        assertThrows(IOException.class, () -> VideoCipher.decrypt(new VideoKeys(other.toString()), "a", object), "another key");
        for (int i : new int[]{0, 6, 15, 30, object.length - 1}) {
            byte[] changed = object.clone();
            changed[i] ^= 1;
            assertThrows(IOException.class, () -> VideoCipher.decrypt(keys, "a", changed), "byte " + i);
        }
        assertThrows(IOException.class, () -> VideoCipher.decrypt(keys, "a", new byte[3]));
    }
}
