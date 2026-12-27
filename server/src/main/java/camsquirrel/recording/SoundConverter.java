package camsquirrel.recording;

import camsquirrel.motion.MotionConfig;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Changes only the sound of a recording; the video is copied. It makes FLAC: browsers play it, and unlike AAC it adds no
 * delay at the start of each file. New recordings are converted once. Those that still have PCM are converted for playback.
 * The mobile app asks for AAC: after a jump, the FLAC decoder of Android reports errors for all the sound that follows.
 */
@Singleton
class SoundConverter implements SoundEditor {
    private static final long TIMEOUT_S = 20;
    /** The player asks for the header and then for the rest: both come from one conversion. */
    private static final int CACHED = 8;
    private static final List<String> FRAGMENTED = List.of("-movflags", "+empty_moov+default_base_moof+frag_keyframe+skip_trailer", "-f", "mp4");
    private static final List<String> FLAC = List.of("-c:v", "copy", "-c:a", "flac", "-sample_fmt", "s16", "-strict", "-2");

    /** The high rate keeps the delay of AAC at 21 ms. */
    private static final List<String> AAC = List.of("-c:v", "copy", "-c:a", "aac", "-ar", "48000", "-b:a", "48k");

    private record Key(long segmentId, boolean aac) {
    }

    @FunctionalInterface
    interface Source {
        byte[] read() throws IOException;
    }

    record Playable(byte[] init, byte[] media) {
    }

    private final String ffmpeg;
    private final Map<Key, CompletableFuture<Playable>> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, CompletableFuture<Playable>> eldest) {
            return size() > CACHED;
        }
    };

    SoundConverter(MotionConfig config) {
        this.ffmpeg = config.ffmpeg();
    }

    /** The recording with sound that a browser can play, or as AAC. {@code silence}: the recording has no sound, add a silent track. */
    Playable playable(long segmentId, boolean silence, boolean aac, Source source) throws IOException {
        Key key = new Key(segmentId, aac);
        CompletableFuture<Playable> mine = new CompletableFuture<>();
        CompletableFuture<Playable> other;
        synchronized (cache) {
            other = cache.putIfAbsent(key, mine);
        }
        if (other == null) {
            try {
                mine.complete(split(convert(source.read(), silence, aac)));
            } catch (IOException | RuntimeException e) {
                synchronized (cache) {
                    cache.remove(key, mine);
                }
                mine.completeExceptionally(e);
            }
        }
        try {
            return (other == null ? mine : other).join();
        } catch (CompletionException e) {
            throw new IOException("Cannot convert the sound: " + e.getCause().getMessage(), e.getCause());
        }
    }

    private byte[] convert(byte[] recording, boolean silence, boolean aac) throws IOException {
        List<String> args = new ArrayList<>(List.of("-i", "pipe:0"));
        if (silence) args.addAll(List.of("-f", "lavfi", "-i", "anullsrc=r=8000:cl=mono", "-shortest"));
        args.addAll(List.of("-map", "0:v", "-map", silence ? "1:a" : "0:a"));
        args.addAll(aac ? AAC : FLAC);
        args.addAll(FRAGMENTED);
        args.add("pipe:1");
        Process p = start(args);
        Thread.startVirtualThread(() -> {
            try (OutputStream in = p.getOutputStream()) {
                in.write(recording);
            } catch (IOException e) {
                // FFmpeg has stopped: its exit code tells it.
            }
        });
        byte[] result = p.getInputStream().readAllBytes();
        check(p);
        return result;
    }

    /**
     * One file that any player opens, from recordings that follow each other. The video is not encoded again: the file can
     * have some more pictures before the start, back to a key frame, and tells the player not to show them.
     *
     * @param startMs the start in the first recording
     * @param endMs   the end in the last recording
     */
    byte[] join(List<Source> recordings, long startMs, long endMs) throws IOException {
        Path dir = Files.createTempDirectory("camsquirrel-video");
        try {
            List<String> list = new ArrayList<>();
            for (Source recording : recordings) {
                String name = list.size() + ".mp4";
                Files.write(dir.resolve(name), recording.read());
                list.add("file '" + name + "'");
            }
            list.add("outpoint " + endMs + "ms");
            Files.write(dir.resolve("list.txt"), list);
            Path result = dir.resolve("video.mp4");
            Process p = start(List.of("-f", "concat", "-ss", startMs + "ms", "-i", dir.resolve("list.txt").toString(), "-map", "0:v", "-map", "0:a?",
                    "-c:v", "copy", "-c:a", "aac", "-movflags", "+faststart", result.toString()));
            p.getOutputStream().close();
            p.getInputStream().readAllBytes();
            check(p);
            return Files.readAllBytes(result);
        } finally {
            try (Stream<Path> files = Files.list(dir)) {
                for (Path f : files.toList()) Files.deleteIfExists(f);
            }
            Files.deleteIfExists(dir);
        }
    }

    @Override
    public void removeSound(Path file) throws IOException {
        replace(file, List.of("-map", "0:v", "-c", "copy"));
    }

    @Override
    public void toFlac(Path file) throws IOException {
        List<String> args = new ArrayList<>(List.of("-map", "0:v", "-map", "0:a"));
        args.addAll(FLAC);
        replace(file, args);
    }

    private void replace(Path file, List<String> options) throws IOException {
        Path changed = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            List<String> args = new ArrayList<>(List.of("-y", "-i", file.toString()));
            args.addAll(options);
            args.addAll(FRAGMENTED);
            args.add(changed.toString());
            Process p = start(args);
            p.getOutputStream().close();
            p.getInputStream().readAllBytes();
            check(p);
            Files.move(changed, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(changed);
        }
    }

    private Process start(List<String> args) throws IOException {
        List<String> command = new ArrayList<>(List.of(ffmpeg, "-loglevel", "error"));
        command.addAll(args);
        Process p = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        // Ends the reading of its output, too.
        Thread.startVirtualThread(() -> {
            try {
                if (!p.waitFor(TIMEOUT_S, TimeUnit.SECONDS)) p.destroyForcibly();
            } catch (InterruptedException e) {
                p.destroyForcibly();
            }
        });
        return p;
    }

    private static void check(Process p) throws IOException {
        int code = p.onExit().join().exitValue();
        if (code != 0) throw new IOException("FFmpeg failed with code " + code);
    }

    private static Playable split(byte[] file) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(file);
        for (int pos = 0; pos + 8 <= file.length; ) {
            int size = b.getInt(pos);
            if (new String(file, pos + 4, 4, StandardCharsets.ISO_8859_1).equals("moof")) {
                return new Playable(Arrays.copyOf(file, pos), Arrays.copyOfRange(file, pos, file.length));
            }
            if (size < 8) break;
            pos += size;
        }
        throw new IOException("FFmpeg wrote no fragment");
    }
}
