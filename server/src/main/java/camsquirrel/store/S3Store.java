package camsquirrel.store;

import camsquirrel.InputException;
import org.jspecify.annotations.Nullable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.DeleteMarkerEntry;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.ObjectLockConfiguration;
import software.amazon.awssdk.services.s3.model.ObjectLockEnabled;
import software.amazon.awssdk.services.s3.model.ObjectLockMode;
import software.amazon.awssdk.services.s3.model.ObjectVersion;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.function.Consumer;

/** A client for one bucket. Without an endpoint, it is AWS S3. Without keys and profile, the default AWS credentials apply. */
class S3Store implements SegmentStore, AutoCloseable {
    private static final Duration TEST_LOCK = Duration.ofMinutes(1);

    private final RemoteSettings config;
    private volatile @Nullable Boolean versioned;
    private final S3Client s3;
    private final @Nullable ProfileCredentials profile;

    S3Store(RemoteSettings config) {
        this.config = config;
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(config.region()))
                .forcePathStyle(config.pathStyle())
                // Many S3-compatible stores do not know the newer default checksums.
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(5)).socketTimeout(Duration.ofSeconds(30)));
        if (config.endpoint() != null) builder.endpointOverride(URI.create(config.endpoint()));
        profile = config.profile() == null ? null : new ProfileCredentials(config.profile());
        if (profile != null) {
            builder.credentialsProvider(profile);
        } else if (config.accessKey() != null) {
            builder.credentialsProvider(StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(config.accessKey(), config.secretKey())));
        }
        this.s3 = builder.build();
    }

    @Override
    public void close() {
        s3.close();
        if (profile != null) profile.close();
    }

    @Override
    public void put(String key, byte[] content, @Nullable Instant lockUntil) throws IOException {
        try {
            putObject(config.prefix() + key, content, lockUntil);
        } catch (SdkException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    @Override
    public byte[] read(String key, long offset, int length) throws IOException {
        try {
            return s3.getObjectAsBytes(r -> r.bucket(config.bucket()).key(config.prefix() + key)
                    .range("bytes=" + offset + "-" + (offset + length - 1))).asByteArrayUnsafe();
        } catch (SdkException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private void putObject(String fullKey, byte[] content, @Nullable Instant lockUntil) {
        s3.putObject(r -> {
            r.bucket(config.bucket()).key(fullKey).contentType("application/octet-stream");
            // S3 needs the checksum for a lock.
            if (lockUntil != null) r.objectLockMode(ObjectLockMode.COMPLIANCE).objectLockRetainUntilDate(lockUntil).contentMD5(md5(content));
        }, RequestBody.fromBytes(content));
    }

    private static String md5(byte[] content) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public byte[] read(String key) throws IOException {
        try {
            return s3.getObjectAsBytes(r -> r.bucket(config.bucket()).key(config.prefix() + key)).asByteArrayUnsafe();
        } catch (SdkException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    @Override
    public void delete(String key) throws IOException {
        try {
            if (versioned()) deleteVersions(config.prefix() + key);
            else s3.deleteObject(r -> r.bucket(config.bucket()).key(config.prefix() + key));
        } catch (SdkException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    /** Object Lock needs versions, but a bucket can also have them without locks. */
    private boolean versioned() {
        Boolean known = versioned;
        if (known == null) {
            try {
                known = s3.getBucketVersioning(r -> r.bucket(config.bucket())).status() != null;
            } catch (S3Exception e) {
                // Not every store knows this request, and not every login has the permission.
                if (e.statusCode() >= 500 && e.statusCode() != 501) throw e;
                known = config.lock();
            }
            versioned = known;
        }
        return known;
    }

    /** A bucket with versions keeps the content after a simple deletion, and it still costs money. */
    private void deleteVersions(String fullKey) {
        for (ListObjectVersionsResponse page : s3.listObjectVersionsPaginator(r -> r.bucket(config.bucket()).prefix(fullKey))) {
            for (ObjectVersion v : page.versions()) if (v.key().equals(fullKey)) deleteVersion(fullKey, v.versionId());
            for (DeleteMarkerEntry d : page.deleteMarkers()) if (d.key().equals(fullKey)) deleteVersion(fullKey, d.versionId());
        }
    }

    private void deleteVersion(String fullKey, String version) {
        s3.deleteObject(r -> r.bucket(config.bucket()).key(fullKey).versionId(version));
    }

    @Override
    public void list(String prefix, Consumer<List<Item>> portion) throws IOException {
        String full = config.prefix() + prefix;
        try {
            if (versioned()) {
                // CamSquirrel deletes the versions, so another program or a thief left the markers. Without them, the objects are visible again.
                for (ListObjectVersionsResponse page : s3.listObjectVersionsPaginator(r -> r.bucket(config.bucket()).prefix(full))) {
                    for (DeleteMarkerEntry d : page.deleteMarkers()) deleteVersion(d.key(), d.versionId());
                }
            }
            for (ListObjectsV2Response page : s3.listObjectsV2Paginator(r -> r.bucket(config.bucket()).prefix(full))) {
                portion.accept(page.contents().stream().map(o -> new Item(o.key().substring(config.prefix().length()), o.size())).toList());
            }
        } catch (SdkException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private void checkLock() {
        try {
            ObjectLockConfiguration lock = s3.getObjectLockConfiguration(r -> r.bucket(config.bucket())).objectLockConfiguration();
            if (lock != null && lock.objectLockEnabled() == ObjectLockEnabled.ENABLED) return;
        } catch (S3Exception e) {
            String code = e.awsErrorDetails() == null ? "" : String.valueOf(e.awsErrorDetails().errorCode());
            // The test after this one has the messages for the others.
            if (!code.equals("ObjectLockConfigurationNotFoundError") && !code.equals("AccessDenied") && !code.equals("NotImplemented")) return;
            if (code.equals("AccessDenied")) throw new InputException("The login has no permission to read the Object Lock settings of this bucket.");
        } catch (SdkException e) {
            return;
        }
        throw new InputException("Object Lock is not on in this bucket. Turn it on in the settings of the bucket first.");
    }

    private void deleteOldTests(String key) {
        try {
            deleteVersions(key);
        } catch (SdkException e) {
            // Its lock is not over yet.
        }
    }

    /** Writes, reads and deletes a small object. Throws an exception with a message for the page. */
    void check() throws InputException {
        String key = config.prefix() + "camsquirrel-test.txt";
        byte[] content = "CamSquirrel".getBytes(StandardCharsets.UTF_8);
        if (profile != null) {
            try {
                profile.resolveCredentials();
            } catch (SdkException e) {
                throw new InputException(e.getMessage());
            }
        }
        String step = "write to";
        if (config.lock()) checkLock();
        try {
            // The lock of the test file is short. The next test deletes what this one leaves.
            if (config.lock()) deleteOldTests(key);
            putObject(key, content, config.lock() ? Instant.now().plus(TEST_LOCK) : null);
            step = "read from";
            byte[] read = s3.getObjectAsBytes(r -> r.bucket(config.bucket()).key(key).range("bytes=0-" + (content.length - 1))).asByteArray();
            if (!Arrays.equals(read, content)) throw new InputException("The bucket returned something else than what was written.");
            // With a lock, the login does not need the permission to delete.
            if (!config.lock()) {
                step = "delete from";
                if (versioned()) deleteVersions(key);
                else s3.deleteObject(r -> r.bucket(config.bucket()).key(key));
            }
        } catch (S3Exception e) {
            String code = e.awsErrorDetails() == null ? "" : String.valueOf(e.awsErrorDetails().errorCode());
            throw new InputException(switch (code) {
                case "NoSuchBucket" -> "There is no bucket with this name.";
                case "InvalidAccessKeyId" -> "The store does not know this access key.";
                case "ExpiredToken" -> "The AWS login has expired.";
                case "SignatureDoesNotMatch" -> "The secret key is wrong.";
                case "AccessDenied" -> (profile == null ? "The access key" : "The AWS profile") + " has no permission to " + step + " this bucket.";
                case "PermanentRedirect", "AuthorizationHeaderMalformed", "IllegalLocationConstraintException" -> "The bucket is in another region.";
                default -> "Cannot " + step + " the bucket: " + (code.isEmpty() ? "" : code + ", ") + "HTTP " + e.statusCode() + ".";
            });
        } catch (SdkException e) {
            Throwable cause = e;
            while (cause.getCause() != null) cause = cause.getCause();
            throw new InputException("Cannot reach the store: " + (cause instanceof UnknownHostException ? "unknown host " : "") + cause.getMessage());
        }
    }
}
