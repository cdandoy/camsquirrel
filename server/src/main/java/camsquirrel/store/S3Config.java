package camsquirrel.store;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.bind.annotation.Bindable;
import org.jspecify.annotations.Nullable;

/** Without {@code endpoint}, the store is AWS S3. Without keys, the default AWS credentials apply. */
@Requires(property = "camsquirrel.s3.bucket")
@ConfigurationProperties("camsquirrel.s3")
public record S3Config(
        @Nullable String endpoint,
        String region,
        String bucket,
        @Bindable(defaultValue = "") String prefix,
        @Nullable String accessKey,
        @Nullable String secretKey,
        @Bindable(defaultValue = "false") boolean pathStyle) {

    @Override
    public String toString() {
        return "S3Config[" + endpoint + ", " + region + ", " + bucket + "/" + prefix + "]";
    }
}
