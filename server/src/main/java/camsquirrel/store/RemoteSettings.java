package camsquirrel.store;

import io.micronaut.core.bind.annotation.Bindable;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * {@code prefix}: before each object key. Empty, or it ends with a slash. In the database, the secret key is encrypted.
 * {@code profile}: of the AWS files, in place of the keys. {@code lock}: with S3 Object Lock.
 */
@Serdeable
public record RemoteSettings(boolean enabled, @Nullable String endpoint, String region, String bucket, String prefix,
                             @Nullable String accessKey, @Nullable String secretKey, @Nullable String profile, boolean pathStyle,
                             @Bindable(defaultValue = "false") boolean lock) {
    RemoteSettings withSecretKey(@Nullable String secret) {
        return new RemoteSettings(enabled, endpoint, region, bucket, prefix, accessKey, secret, profile, pathStyle, lock);
    }

    /** The objects are the same. */
    boolean samePlace(RemoteSettings o) {
        return Objects.equals(endpoint, o.endpoint) && bucket.equals(o.bucket) && prefix.equals(o.prefix);
    }

    @Override
    public String toString() {
        return "RemoteSettings[" + endpoint + ", " + region + ", " + bucket + "/" + prefix + "]";
    }
}
