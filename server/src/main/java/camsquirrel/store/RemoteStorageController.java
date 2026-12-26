package camsquirrel.store;

import camsquirrel.InputException;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;

@Controller("/api/settings/remote")
@ExecuteOn(TaskExecutors.BLOCKING)
class RemoteStorageController {
    private static final Pattern BUCKET = Pattern.compile("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]");
    private static final Pattern REGION = Pattern.compile("[a-z0-9-]{1,40}");

    private final RemoteStorage storage;

    RemoteStorageController(RemoteStorage storage) {
        this.storage = storage;
    }

    /** The secret key never leaves the server. {@code profiles}: those of the AWS files of the server. The counts are explained at {@link RemoteStorage.Counts}. */
    @Serdeable
    record View(boolean enabled, @Nullable String endpoint, String region, String bucket, String prefix, @Nullable String accessKey,
                boolean hasSecretKey, @Nullable String profile, List<String> profiles, boolean pathStyle, boolean lock, long stored, long onlyRemote, long waiting,
                long undecided, long photos, long photosWaiting, @Nullable String error) {
    }

    /** Without {@code secretKey}, the stored one stays. With a {@code profile}, there are no keys. */
    @Serdeable
    record Input(boolean enabled, @Nullable String endpoint, @Nullable String region, @Nullable String bucket, @Nullable String prefix,
                 @Nullable String accessKey, @Nullable String secretKey, @Nullable String profile, boolean pathStyle, boolean lock) {
    }

    @Get
    View get() {
        RemoteSettings s = storage.settings();
        if (s == null) s = new RemoteSettings(false, null, "us-east-1", "", "", null, null, null, false, false);
        RemoteStorage.Counts c = storage.counts();
        return new View(s.enabled(), s.endpoint(), s.region(), s.bucket(), s.prefix(), s.accessKey(), s.secretKey() != null, s.profile(), ProfileCredentials.names(), s.pathStyle(), s.lock(),
                c.stored(), c.onlyRemote(), c.waiting(), c.undecided(), c.photos(), c.photosWaiting(), storage.error());
    }

    @Put
    View set(@Body Input in) throws IOException {
        storage.change(settings(in, storage.settings()));
        return get();
    }

    static RemoteSettings settings(Input in, @Nullable RemoteSettings old) {
        String endpoint = text(in.endpoint()), region = text(in.region()), bucket = text(in.bucket()), prefix = text(in.prefix());
        String accessKey = text(in.accessKey()), secretKey = text(in.secretKey()), profile = text(in.profile());
        if (bucket == null || !BUCKET.matcher(bucket).matches()) {
            throw new InputException("Enter the name of the bucket: 3 to 63 small letters, digits, dots and hyphens.");
        }
        if (region == null || !REGION.matcher(region).matches()) throw new InputException("Enter the region, for example us-east-1.");
        if (endpoint != null) endpoint = endpoint(endpoint);
        if (prefix != null) prefix = prefix.replaceAll("^/+|/+$", "");
        prefix = prefix == null || prefix.isEmpty() ? "" : prefix + "/";
        if (profile != null) {
            accessKey = secretKey = null;
        } else if (accessKey == null) {
            throw new InputException("Enter an access key, or choose an AWS profile.");
        } else if (secretKey == null) {
            if (old == null || old.secretKey() == null || !accessKey.equals(old.accessKey())) throw new InputException("Enter the secret key.");
            secretKey = old.secretKey();
        }
        return new RemoteSettings(in.enabled(), endpoint, region, bucket, prefix, accessKey, secretKey, profile, in.pathStyle(), in.lock());
    }

    private static String endpoint(String text) {
        try {
            URI uri = URI.create(text.replaceAll("/+$", ""));
            if (uri.getHost() != null && ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))) return uri.toString();
        } catch (IllegalArgumentException e) {
            // The same message.
        }
        throw new InputException("Enter an endpoint such as https://s3.example.com, or leave it empty for AWS.");
    }

    private static @Nullable String text(@Nullable String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
