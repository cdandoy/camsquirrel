package camsquirrel.store;

import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.profiles.ProfileFile;
import software.amazon.awssdk.profiles.ProfileFileSupplier;

import java.util.List;

/**
 * The login of a profile in the AWS files of the user that runs the server ({@code ~/.aws/config} and
 * {@code credentials}). With {@code credential_process}, a program gives temporary credentials, and the AWS client asks
 * it again before they expire.
 */
class ProfileCredentials implements AwsCredentialsProvider, AutoCloseable {
    private final String profile;
    private final ProfileCredentialsProvider provider;

    ProfileCredentials(String profile) {
        this.profile = profile;
        this.provider = ProfileCredentialsProvider.builder().profileName(profile).profileFile(ProfileFileSupplier.defaultSupplier()).build();
    }

    /** All problems of a profile have the same type, for example also a missing library. */
    @Override
    public AwsCredentials resolveCredentials() {
        try {
            return provider.resolveCredentials();
        } catch (RuntimeException e) {
            throw SdkClientException.create("The AWS profile \"" + profile + "\" gives no login: " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        provider.close();
    }

    static List<String> names() {
        try {
            return ProfileFile.defaultProfileFile().profiles().keySet().stream().sorted().toList();
        } catch (RuntimeException e) {
            return List.of(); // A file that nobody can read.
        }
    }
}
