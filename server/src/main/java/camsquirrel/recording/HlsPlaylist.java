package camsquirrel.recording;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** An HLS playlist over the recorded files: each one is a complete fMP4, so its header is its own init section. */
final class HlsPlaylist {
    private HlsPlaylist() {
    }

    /** @param open more segments can follow: the player reads the playlist again */
    static String of(List<Segment> segments, boolean open) {
        return of(segments, open, false);
    }

    /** @param aac the sound as AAC, not as FLAC */
    static String of(List<Segment> segments, boolean open, boolean aac) {
        long target = segments.stream().mapToLong(Segment::durationMs).max().orElse(1000);
        StringBuilder out = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n")
                .append("#EXT-X-PLAYLIST-TYPE:").append(open ? "EVENT" : "VOD").append('\n')
                .append("#EXT-X-TARGETDURATION:").append(Math.ceilDiv(target, 1000)).append('\n');
        // A player cannot join files with and without sound: the server adds a silent track to the others.
        boolean sound = segments.stream().anyMatch(Segment::hasSound);
        for (Segment s : segments) {
            String options = !sound ? "" : (s.hasSound() ? "" : "?silence=true") + (!aac ? "" : s.hasSound() ? "?aac=true" : "&aac=true");
            String uri = "/api/segments/" + s.id() + "/";
            out.append("#EXT-X-DISCONTINUITY\n")
                    .append("#EXT-X-PROGRAM-DATE-TIME:").append(Instant.ofEpochMilli(s.startedAt())).append('\n')
                    .append("#EXT-X-MAP:URI=\"").append(uri).append("init.mp4").append(options).append("\"\n")
                    .append(String.format(Locale.ROOT, "#EXTINF:%.3f,\n", s.durationMs() / 1000.0))
                    .append(uri).append("media.m4s").append(options).append('\n');
        }
        if (!open) out.append("#EXT-X-ENDLIST\n");
        return out.toString();
    }
}
