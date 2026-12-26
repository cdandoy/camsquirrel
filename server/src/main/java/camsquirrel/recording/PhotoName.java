package camsquirrel.recording;

import camsquirrel.recognition.Thing;
import camsquirrel.store.VideoKeys;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The name of a photo in the remote store, enough to restore it like {@link RemoteName}:
 * {@code install-<key id>/<camera>/<day>/p<time>_<start of the motion>_<things>.csq}. The things are hidden with the key:
 * the names are not encrypted, and must not tell when somebody was there.
 */
record PhotoName(String cameraId, long takenAt, long eventStartedAt, Set<Thing> things) {
    private static final Pattern NAME = Pattern.compile("(([a-z0-9-]+)/\\d{4}-\\d{2}-\\d{2}/p(\\d{1,15})_(\\d{1,15}))_([0-9a-f]{2})\\.csq");

    String text(VideoKeys.Key key) {
        String base = cameraId + "/" + Instant.ofEpochMilli(takenAt).atZone(ZoneOffset.UTC).toLocalDate() + "/p" + takenAt + "_" + eventStartedAt;
        int bits = 0;
        for (Thing t : things) bits |= 1 << t.ordinal();
        return base + "_" + String.format("%02x", bits ^ mask(key, base)) + ".csq";
    }

    static boolean matches(String text) {
        return NAME.matcher(text).matches();
    }

    /** Empty for another kind of object. */
    static Optional<PhotoName> parse(VideoKeys.Key key, String text) {
        Matcher m = NAME.matcher(text);
        if (!m.matches()) return Optional.empty();
        int bits = Integer.parseInt(m.group(5), 16) ^ mask(key, m.group(1));
        Set<Thing> things = EnumSet.noneOf(Thing.class);
        for (Thing t : Thing.values()) if ((bits & 1 << t.ordinal()) != 0) things.add(t);
        return Optional.of(new PhotoName(m.group(2), Long.parseLong(m.group(3)), Long.parseLong(m.group(4)), things));
    }

    private static int mask(VideoKeys.Key key, String base) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.bytes(), "HmacSHA256"));
            return mac.doFinal(("CamSquirrel photo " + base).getBytes(StandardCharsets.UTF_8))[0] & 255;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
