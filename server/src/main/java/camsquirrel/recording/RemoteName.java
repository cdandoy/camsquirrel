package camsquirrel.recording;

import camsquirrel.store.VideoKeys;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The name of a recording in the remote store. It has all that the database needs, so that a list of the names is enough
 * to restore it: {@code install-<key id>/<camera>/<day>/<seconds>-<microseconds>_<duration ms>_<init size>_<PCM track>_<m|n>.csq}.
 *
 * @param motion there is a motion in the recording itself, not only near it
 */
record RemoteName(String relPath, String cameraId, long startedAt, long durationMs, long initSize, int pcmTrack, boolean motion) {
    private static final Pattern NAME = Pattern.compile("(([a-z0-9-]+)/\\d{4}-\\d{2}-\\d{2}/(\\d{1,12})-(\\d{6}))_(\\d{1,9})_(\\d{1,9})_(-?\\d{1,9})_([mn])\\.csq");

    static RemoteName of(Segment s, boolean motion) {
        return new RemoteName(s.relPath(), s.cameraId(), s.startedAt(), s.durationMs(), s.initSize(), s.pcmTrack(), motion);
    }

    /** All objects of the installations that use this key. */
    static String folder(VideoKeys.Key key) {
        return "install-" + key.id() + "/";
    }

    /** The part that is authenticated: without the folder of the installation. */
    static String inFolder(String key) {
        return key.substring(key.indexOf('/') + 1);
    }

    String text() {
        return relPath.replaceAll("\\.mp4$", "") + "_" + durationMs + "_" + initSize + "_" + pcmTrack + "_" + (motion ? "m" : "n") + ".csq";
    }

    /** Empty for another kind of object. */
    static Optional<RemoteName> parse(String text) {
        Matcher m = NAME.matcher(text);
        if (!m.matches()) return Optional.empty();
        return Optional.of(new RemoteName(m.group(1) + ".mp4", m.group(2), Long.parseLong(m.group(3)) * 1000 + Long.parseLong(m.group(4)) / 1000,
                Long.parseLong(m.group(5)), Long.parseLong(m.group(6)), Integer.parseInt(m.group(7)), m.group(8).equals("m")));
    }
}
