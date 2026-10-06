package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;
import java.util.List;

/**
 * Settings of the content-addressed asset store.
 *
 * @param enabled whether asset behavior is enabled
 * @param bucket bucket containing pending and published assets
 * @param uploadEndpoint endpoint reachable by callers for presigned uploads
 * @param maxSizeBytes maximum accepted asset size
 * @param allowedContentTypes configured media types
 * @param uploadTtl lifetime of a presigned upload URL
 * @param maxConcurrentConfirms maximum simultaneous confirmations
 * @param tempDir directory for bounded confirmation copies
 * @param pendingRetention retention for abandoned pending objects
 * @param sweepEnabled whether pending cleanup is enabled
 * @param sweepBatch maximum deletions in one sweep
 * @param sweepMaxDuration maximum wall-clock duration of a sweep
 */
@SuppressWarnings("PMD.CommentSize")
@ConfigurationProperties(prefix = "users.assets")
public record AssetProperties(boolean enabled, String bucket,
                              @Name("upload-endpoint") String uploadEndpoint,
                              @Name("max-size-bytes") long maxSizeBytes,
                              @Name("allowed-content-types") List<String> allowedContentTypes,
                              @Name("upload-ttl") Duration uploadTtl,
                              @Name("max-concurrent-confirms") int maxConcurrentConfirms,
                              @Name("temp-dir") String tempDir,
                              @Name("pending-retention") Duration pendingRetention,
                              @Name("sweep-enabled") boolean sweepEnabled,
                              @Name("sweep-batch") int sweepBatch,
                              @Name("sweep-max-duration") Duration sweepMaxDuration) {

    /** Validates settings that could never work. */
    public AssetProperties {
        if (allowedContentTypes == null || allowedContentTypes.stream().allMatch(String::isBlank)) {
            throw new IllegalArgumentException("users.assets.allowed-content-types must not be empty");
        }
        allowedContentTypes = allowedContentTypes.stream().map(String::trim)
                .filter(s -> !s.isEmpty()).toList();
        if (maxSizeBytes <= 0) {
            throw new IllegalArgumentException("users.assets.max-size-bytes must be positive");
        }
        if (maxConcurrentConfirms <= 0) {
            throw new IllegalArgumentException("users.assets.max-concurrent-confirms must be positive");
        }
        if (sweepBatch <= 0) {
            throw new IllegalArgumentException("users.assets.sweep-batch must be positive");
        }
    }
}
