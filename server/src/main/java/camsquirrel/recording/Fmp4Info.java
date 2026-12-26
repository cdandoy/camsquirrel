package camsquirrel.recording;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * The facts that playback needs about a fragmented MP4 file.
 *
 * @param initSize   bytes before the first fragment
 * @param size       bytes up to the end of the last complete fragment; less than the file after a power loss
 * @param durationMs duration of the video track, or of the longest track without video
 * @param pcmTrack   id of the track with raw PCM sound, which browsers refuse; 0 for other sound; or {@link #NO_SOUND}
 */
public record Fmp4Info(long initSize, long size, long durationMs, int pcmTrack) {
    public static final int NO_SOUND = -1;

    private static final class Track {
        long timescale = 1;
        boolean video;
        boolean sound;
        boolean pcm;
        long defaultDuration;
        long start = -1;
        long end;

        long durationMs() {
            return start < 0 ? 0 : (end - start) * 1000 / timescale;
        }
    }

    public static Fmp4Info read(Path file) throws IOException {
        Map<Integer, Track> tracks = new HashMap<>();
        long init = -1;
        long valid = 0;
        try (FileChannel channel = FileChannel.open(file)) {
            long length = channel.size();
            ByteBuffer pending = null;
            for (long pos = 0; pos + 8 <= length; ) {
                ByteBuffer header = read(channel, pos, (int) Math.min(16, length - pos));
                long size = Integer.toUnsignedLong(header.getInt());
                String type = fourCc(header);
                if (size == 1 && header.remaining() >= 8) size = header.getLong();
                if (size < 8 || pos + size > length) break;
                switch (type) {
                    case "moov" -> boxes(body(channel, pos, size), (t, b) -> moov(tracks, t, b));
                    case "moof" -> {
                        if (init < 0) init = pos;
                        pending = body(channel, pos, size);
                    }
                    case "mdat" -> {
                        if (pending != null) {
                            boxes(pending, (t, b) -> {
                                if (t.equals("traf")) traf(tracks, b);
                            });
                            pending = null;
                            valid = pos + size;
                        }
                    }
                    default -> {
                    }
                }
                pos += size;
            }
        }
        if (init < 0 || valid == 0) throw new IOException("No complete fragment in " + file);
        long duration = tracks.values().stream().filter(t -> t.video).mapToLong(Track::durationMs).max()
                .orElseGet(() -> tracks.values().stream().mapToLong(Track::durationMs).max().orElse(0));
        int pcm = tracks.entrySet().stream().filter(e -> e.getValue().pcm).mapToInt(Map.Entry::getKey).findFirst()
                .orElse(tracks.values().stream().anyMatch(t -> t.sound) ? 0 : NO_SOUND);
        return new Fmp4Info(init, valid, duration, pcm);
    }

    /**
     * Hides a track from the player: renames its boxes to "free", so that no other byte moves.
     *
     * @param bytes the init section, or whole fragments
     */
    static void hideTrack(byte[] bytes, int trackId) {
        ByteBuffer all = ByteBuffer.wrap(bytes);
        boxes(all, (type, box) -> {
            if (type.equals("moov")) {
                boxes(box, (t, b) -> {
                    if (t.equals("trak")) {
                        boxes(b, (t2, b2) -> {
                            if (t2.equals("tkhd") && trackId(b2) == trackId) rename(b);
                        });
                    } else if (t.equals("mvex")) {
                        boxes(b, (t2, b2) -> {
                            if (t2.equals("trex") && b2.getInt(4) == trackId) rename(b2);
                        });
                    }
                });
            } else if (type.equals("moof")) {
                boxes(box, (t, b) -> {
                    if (t.equals("traf")) {
                        boxes(b, (t2, b2) -> {
                            if (t2.equals("tfhd") && b2.getInt(4) == trackId) rename(b);
                        });
                    }
                });
            }
        });
    }

    private static void rename(ByteBuffer body) {
        System.arraycopy("free".getBytes(StandardCharsets.ISO_8859_1), 0, body.array(), body.arrayOffset() - 4, 4);
    }

    private static int trackId(ByteBuffer tkhd) {
        return tkhd.getInt(tkhd.get(0) == 1 ? 20 : 12);
    }

    private static void moov(Map<Integer, Track> tracks, String type, ByteBuffer box) {
        if (type.equals("trak")) {
            Track track = new Track();
            boxes(box, (t, b) -> {
                if (t.equals("tkhd")) {
                    tracks.put(trackId(b), track);
                } else if (t.equals("mdia")) {
                    boxes(b, (t2, b2) -> {
                        if (t2.equals("mdhd")) {
                            track.timescale = Integer.toUnsignedLong(b2.getInt(b2.get(0) == 1 ? 20 : 12));
                        } else if (t2.equals("hdlr")) {
                            String handler = fourCc(b2.position(8));
                            track.video = handler.equals("vide");
                            track.sound = handler.equals("soun");
                        } else if (t2.equals("minf")) {
                            boxes(b2, (t3, b3) -> {
                                if (t3.equals("stbl")) boxes(b3, (t4, b4) -> {
                                    if (t4.equals("stsd")) track.pcm = Set.of("ipcm", "fpcm").contains(fourCc(b4.position(12)));
                                });
                            });
                        }
                    });
                }
            });
        } else if (type.equals("mvex")) {
            boxes(box, (t, b) -> {
                if (t.equals("trex")) {
                    Track track = tracks.get(b.getInt(4));
                    if (track != null) track.defaultDuration = Integer.toUnsignedLong(b.getInt(12));
                }
            });
        }
    }

    private static void traf(Map<Integer, Track> tracks, ByteBuffer traf) {
        Track[] current = {null};
        long[] defaultDuration = {0};
        long[] time = {0};
        boxes(traf, (type, b) -> {
            int versionAndFlags = b.getInt();
            int flags = versionAndFlags & 0xFFFFFF;
            switch (type) {
                case "tfhd" -> {
                    current[0] = tracks.get(b.getInt());
                    if (current[0] == null) return;
                    if ((flags & 0x1) != 0) b.getLong();
                    if ((flags & 0x2) != 0) b.getInt();
                    defaultDuration[0] = (flags & 0x8) != 0 ? Integer.toUnsignedLong(b.getInt()) : current[0].defaultDuration;
                }
                case "tfdt" -> {
                    time[0] = versionAndFlags >>> 24 == 1 ? b.getLong() : Integer.toUnsignedLong(b.getInt());
                    if (current[0] != null && current[0].start < 0) current[0].start = time[0];
                }
                case "trun" -> {
                    if (current[0] == null) return;
                    int samples = b.getInt();
                    if ((flags & 0x1) != 0) b.getInt();
                    if ((flags & 0x4) != 0) b.getInt();
                    int others = Integer.bitCount(flags & 0xE00) * 4;
                    if ((flags & 0x100) == 0) {
                        time[0] += samples * defaultDuration[0];
                    } else {
                        for (int i = 0; i < samples; i++) {
                            time[0] += Integer.toUnsignedLong(b.getInt());
                            b.position(b.position() + others);
                        }
                    }
                    current[0].end = Math.max(current[0].end, time[0]);
                }
                default -> {
                }
            }
        });
    }

    private static void boxes(ByteBuffer parent, BiConsumer<String, ByteBuffer> visitor) {
        ByteBuffer b = parent.slice();
        while (b.remaining() >= 8) {
            int start = b.position();
            int size = b.getInt();
            String type = fourCc(b);
            if (size < 8 || size > b.limit() - start) return;
            visitor.accept(type, b.slice(start + 8, size - 8));
            b.position(start + size);
        }
    }

    private static String fourCc(ByteBuffer b) {
        byte[] name = new byte[4];
        b.get(name);
        return new String(name, StandardCharsets.ISO_8859_1);
    }

    private static ByteBuffer body(FileChannel channel, long pos, long size) throws IOException {
        if (size > 16 * 1024 * 1024) throw new IOException("Metadata box of " + size + " bytes");
        return read(channel, pos + 8, (int) size - 8);
    }

    private static ByteBuffer read(FileChannel channel, long pos, int length) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(length);
        while (b.hasRemaining()) {
            if (channel.read(b, pos + b.position()) < 0) throw new IOException("Unexpected end of file");
        }
        return b.flip();
    }
}
