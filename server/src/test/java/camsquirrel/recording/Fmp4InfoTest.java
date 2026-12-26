package camsquirrel.recording;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class Fmp4InfoTest {
    @TempDir
    Path dir;

    static byte[] sample() throws IOException {
        try (var in = Fmp4InfoTest.class.getResourceAsStream("/segment.mp4")) {
            return in.readAllBytes();
        }
    }

    @Test
    void readsDurationAndInitSize() throws IOException {
        byte[] bytes = sample();
        Fmp4Info info = Fmp4Info.read(Files.write(dir.resolve("a.mp4"), bytes));
        assertEquals(4000, info.durationMs());
        assertEquals("moof", new String(bytes, (int) info.initSize() + 4, 4));
        assertTrue(info.size() <= bytes.length);
    }

    @Test
    void ignoresAnIncompleteLastFragment() throws IOException {
        byte[] bytes = sample();
        Fmp4Info whole = Fmp4Info.read(Files.write(dir.resolve("a.mp4"), bytes));
        Path cut = Files.write(dir.resolve("b.mp4"), Arrays.copyOf(bytes, (int) whole.size() - 10));
        Fmp4Info info = Fmp4Info.read(cut);
        assertEquals(3000, info.durationMs());
        assertTrue(info.size() < whole.size() - 10);
    }

    @Test
    void hidesThePcmTrackWithoutMovingBytes() throws IOException {
        byte[] bytes = sample();
        assertEquals(2, Fmp4Info.read(Files.write(dir.resolve("a.mp4"), bytes)).pcmTrack());
        byte[] hidden = bytes.clone();
        Fmp4Info.hideTrack(hidden, 2);
        Fmp4Info info = Fmp4Info.read(Files.write(dir.resolve("b.mp4"), hidden));
        assertEquals(Fmp4Info.NO_SOUND, info.pcmTrack());
        assertEquals(4000, info.durationMs());
        assertEquals(bytes.length, hidden.length);
    }

    @Test
    void refusesAFileWithoutFragment() throws IOException {
        Path file = Files.write(dir.resolve("c.mp4"), Arrays.copyOf(sample(), 200));
        assertThrows(IOException.class, () -> Fmp4Info.read(file));
    }
}
