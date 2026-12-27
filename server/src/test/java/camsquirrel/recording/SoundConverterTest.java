package camsquirrel.recording;

import camsquirrel.motion.MotionConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Needs FFmpeg, like the server. */
class SoundConverterTest {
    @TempDir
    Path dir;

    private static SoundConverter converter(String ffmpeg) {
        return new SoundConverter(new MotionConfig(ffmpeg, Duration.ofSeconds(10), Duration.ofSeconds(10)));
    }

    private Fmp4Info info(SoundConverter.Playable p) throws IOException {
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        file.write(p.init());
        file.write(p.media());
        return Fmp4Info.read(Files.write(dir.resolve("playable.mp4"), file.toByteArray()));
    }

    @Test
    void makesSoundThatABrowserPlays() throws IOException {
        SoundConverter converter = converter("ffmpeg");
        AtomicInteger reads = new AtomicInteger();
        SoundConverter.Playable p = null;
        for (int i = 0; i < 2; i++) {
            p = converter.playable(1, false, false, () -> {
                reads.incrementAndGet();
                return Fmp4InfoTest.sample();
            });
        }
        assertEquals(1, reads.get(), "the second request uses the first conversion");
        assertEquals(0, info(p).pcmTrack());
        assertEquals(4000, info(p).durationMs(), 100);
    }

    @Test
    void removesTheSoundAndAddsSilence() throws IOException {
        Path file = Files.write(dir.resolve("a.mp4"), Fmp4InfoTest.sample());
        SoundConverter converter = converter("ffmpeg");
        converter.removeSound(file);
        Fmp4Info silent = Fmp4Info.read(file);
        assertEquals(Fmp4Info.NO_SOUND, silent.pcmTrack());
        assertEquals(4000, silent.durationMs(), 100);
        Fmp4Info filled = info(converter.playable(2, true, false, () -> Files.readAllBytes(file)));
        assertEquals(0, filled.pcmTrack());
        assertEquals(4000, filled.durationMs(), 100);
    }

    /** The app and a browser can play the same recording at the same time. */
    @Test
    void makesAacForTheMobileApp() throws IOException {
        SoundConverter converter = converter("ffmpeg");
        Path flac = Files.write(dir.resolve("a.mp4"), Fmp4InfoTest.sample());
        converter.toFlac(flac);
        SoundConverter.Playable aac = converter.playable(4, false, true, () -> Files.readAllBytes(flac));
        SoundConverter.Playable other = converter.playable(4, false, false, () -> Files.readAllBytes(flac));
        assertTrue(new String(aac.init(), java.nio.charset.StandardCharsets.ISO_8859_1).contains("mp4a"));
        assertTrue(new String(other.init(), java.nio.charset.StandardCharsets.ISO_8859_1).contains("fLaC"));
        assertEquals(4000, info(aac).durationMs(), 100);
    }

    @Test
    void convertsAFileToFlac() throws IOException {
        Path file = Files.write(dir.resolve("a.mp4"), Fmp4InfoTest.sample());
        converter("ffmpeg").toFlac(file);
        Fmp4Info info = Fmp4Info.read(file);
        assertEquals(0, info.pcmTrack());
        assertEquals(4000, info.durationMs(), 100);
        assertTrue(new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.ISO_8859_1).contains("fLaC"));
    }

    @Test
    void joinsOnlyTheChosenPart() throws IOException {
        SoundConverter converter = converter("ffmpeg");
        SoundConverter.Source sample = Fmp4InfoTest::sample;
        assertEquals(8000, durationMs(converter.join(List.of(sample, sample), 0, 4000)), 400);
        assertEquals(5000, durationMs(converter.join(List.of(sample, sample), 1500, 2500)), 500);
        assertEquals(1000, durationMs(converter.join(List.of(sample), 1500, 2500)), 300);
    }

    /** What a player shows, from the header of the file. */
    private static long durationMs(byte[] video) {
        int header = new String(video, StandardCharsets.ISO_8859_1).indexOf("mvhd");
        ByteBuffer b = ByteBuffer.wrap(video);
        return b.getInt(header + 20) * 1000L / b.getInt(header + 16);
    }

    @Test
    void leavesTheFileUnchangedAfterAnError() throws IOException {
        Path file = Files.write(dir.resolve("a.mp4"), Fmp4InfoTest.sample());
        assertThrows(IOException.class, () -> converter("no-such-ffmpeg").removeSound(file));
        assertArrayEquals(Fmp4InfoTest.sample(), Files.readAllBytes(file));
        assertThrows(IOException.class, () -> converter("ffmpeg").playable(3, false, false, () -> new byte[100]));
    }
}
